/* SPDX-License-Identifier: GPL-3.0-or-later
 * Android-native package constructor. It never receives a block device.
 * Mount namespaces alone do not contain hardware effects. Keep sysfs empty,
 * /dev and /run private, and proc read-only with foreign root processes masked.
 */
#define _GNU_SOURCE
#include <errno.h>
#include <dirent.h>
#include <fcntl.h>
#include <linux/audit.h>
#include <linux/capability.h>
#include <linux/filter.h>
#include <linux/seccomp.h>
#include <sched.h>
#include <signal.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mount.h>
#include <sys/prctl.h>
#include <sys/resource.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/sysmacros.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <unistd.h>
#include <grp.h>
#include <limits.h>

static void fail(const char *message) { perror(message);exit(2); }
static void directory(const char *path,mode_t mode)
{
    struct stat st;
    if(mkdir(path,mode) && errno!=EEXIST)fail(path);
    if(lstat(path,&st) || !S_ISDIR(st.st_mode)) {errno=EINVAL;fail(path);}
}
static void private_mounts(const char *root)
{
    if(unshare(CLONE_NEWNS) || mount(NULL,"/",NULL,MS_REC|MS_PRIVATE,NULL))fail("Private mount namespace");
    if(chdir(root))fail("Enter build directory");
    if(mount(root,root,NULL,MS_BIND|MS_REC,NULL) ||
       mount(NULL,root,NULL,MS_REMOUNT|MS_BIND|MS_NOSUID|MS_NODEV,NULL))fail("Isolate rootfs mount");
    directory("dev",0755);directory("sys",0755);directory("proc",0755);directory("run",0755);
    if(mount("tmpfs","dev","tmpfs",MS_NOSUID|MS_NOEXEC,"size=1M,mode=755") ||
       mount("tmpfs","run","tmpfs",MS_NOSUID|MS_NODEV|MS_NOEXEC,"size=16M,mode=755") ||
       mount("tmpfs","sys","tmpfs",MS_RDONLY|MS_NOSUID|MS_NODEV|MS_NOEXEC,"size=4k,mode=555"))fail("Create isolated virtual filesystems");
    const char *names[]={"null","zero","full","random","urandom"};
    const unsigned minors[]={3,5,7,8,9};
    for(size_t i=0;i<5;i++) {
        char path[64];snprintf(path,sizeof(path),"dev/%s",names[i]);
        if(mknod(path,S_IFCHR|0666,makedev(1,minors[i])) || chmod(path,0666))fail("Create safe character device");
    }
    /* Old-kernel musl uses /proc/self/fd for file operations. A per-mount
       read-only proc bind supplies that API without changing procfs's global
       hidepid options. Drop SETUID and SYS_PTRACE and fail closed if any
       foreign process root is reachable after capability reduction. */
    if(mount("/proc","proc",NULL,MS_BIND,NULL) ||
       mount(NULL,"proc",NULL,MS_REMOUNT|MS_BIND|MS_RDONLY|MS_NOSUID|MS_NODEV|MS_NOEXEC,NULL))fail("Make proc bind read-only");
    /* Mask pre-existing root processes as well: some Android daemons run as
       UID 0 with no capabilities, so dropping SYS_PTRACE alone is insufficient.
       The mandatory post-drop scan below checks the result before any APK runs. */
    directory("run/.rr-empty-proc",0555);
    DIR *processes=opendir("/proc");if(!processes)fail("List host process roots");
    struct dirent *entry;
    while((entry=readdir(processes))) {
        if(entry->d_name[0]<'0' || entry->d_name[0]>'9' || atoi(entry->d_name)==getpid())continue;
        char source[320],target[320];struct stat process;
        snprintf(source,sizeof(source),"/proc/%s",entry->d_name);
        if(stat(source,&process) || process.st_uid)continue;
        snprintf(target,sizeof(target),"proc/%s",entry->d_name);
        if(mount("run/.rr-empty-proc",target,NULL,MS_BIND,NULL) && errno!=ENOENT)fail("Mask host root process");
    }
    closedir(processes);
    if(chroot(".") || chdir("/"))fail("Enter isolated rootfs");
}
#define DENY(call) BPF_JUMP(BPF_JMP|BPF_JEQ|BPF_K,(call),0,1), BPF_STMT(BPF_RET|BPF_K,SECCOMP_RET_ERRNO|EPERM)
static void restrict_process(void)
{
    uint64_t allowed=(1ULL<<CAP_CHOWN)|(1ULL<<CAP_DAC_OVERRIDE)|(1ULL<<CAP_FOWNER)|
        (1ULL<<CAP_FSETID)|(1ULL<<CAP_SETGID)|
        (1ULL<<CAP_SYS_CHROOT)|(1ULL<<CAP_SETFCAP);
    for(int cap=0;cap<=CAP_LAST_CAP;cap++)
        if(!(allowed&(1ULL<<cap)) && prctl(PR_CAPBSET_DROP,cap,0,0,0) && errno!=EINVAL)fail("Drop capability bounding set");
    struct __user_cap_header_struct header={_LINUX_CAPABILITY_VERSION_3,0};
    struct __user_cap_data_struct data[2]={{0},{0}};
    for(int i=0;i<2;i++)data[i].effective=data[i].permitted=(uint32_t)(allowed>>(32*i));
    gid_t internet=3003;
    if(setgroups(1,&internet) || syscall(SYS_capset,&header,data))fail("Restrict build capabilities");
    if(prctl(PR_SET_NO_NEW_PRIVS,1,0,0,0))fail("Disable privilege escalation");
    struct sock_filter filter[]={
        BPF_STMT(BPF_LD|BPF_W|BPF_ABS,offsetof(struct seccomp_data,arch)),
        BPF_JUMP(BPF_JMP|BPF_JEQ|BPF_K,AUDIT_ARCH_AARCH64,1,0),
        BPF_STMT(BPF_RET|BPF_K,SECCOMP_RET_KILL_PROCESS),
        BPF_STMT(BPF_LD|BPF_W|BPF_ABS,offsetof(struct seccomp_data,nr)),
        DENY(__NR_mount),DENY(__NR_umount2),DENY(__NR_pivot_root),DENY(__NR_setns),DENY(__NR_unshare),
        DENY(__NR_reboot),DENY(__NR_init_module),DENY(__NR_finit_module),DENY(__NR_delete_module),
        DENY(__NR_kexec_load),DENY(__NR_kexec_file_load),DENY(__NR_swapon),DENY(__NR_swapoff),
        DENY(__NR_ptrace),DENY(__NR_process_vm_readv),DENY(__NR_process_vm_writev),
        DENY(__NR_open_by_handle_at),DENY(__NR_name_to_handle_at),
        DENY(__NR_mknodat),DENY(__NR_bpf),DENY(__NR_perf_event_open),
        DENY(__NR_keyctl),DENY(__NR_add_key),DENY(__NR_request_key),DENY(__NR_acct),DENY(__NR_syslog),
        DENY(__NR_kill),DENY(__NR_tkill),DENY(__NR_tgkill),
        BPF_JUMP(BPF_JMP|BPF_JEQ|BPF_K,__NR_socket,0,5),
        BPF_STMT(BPF_LD|BPF_W|BPF_ABS,offsetof(struct seccomp_data,args[0])),
        BPF_JUMP(BPF_JMP|BPF_JEQ|BPF_K,AF_UNIX,3,0),
        BPF_JUMP(BPF_JMP|BPF_JEQ|BPF_K,AF_INET,2,0),
        BPF_JUMP(BPF_JMP|BPF_JEQ|BPF_K,AF_INET6,1,0),
        BPF_STMT(BPF_RET|BPF_K,SECCOMP_RET_ERRNO|EPERM),
        BPF_STMT(BPF_RET|BPF_K,SECCOMP_RET_ALLOW)
    };
    struct sock_fprog program={sizeof(filter)/sizeof(*filter),filter};
    if(prctl(PR_SET_SECCOMP,SECCOMP_MODE_FILTER,&program))fail("Install syscall restrictions");
    struct rlimit no_core={0,0},descriptors={1024,1024};
    if(setrlimit(RLIMIT_CORE,&no_core) || setrlimit(RLIMIT_NOFILE,&descriptors))fail("Set build resource limits");
    errno=0;int priority=nice(15);
    if(priority==-1 && errno)fail("Lower build priority");
    (void)syscall(SYS_ioprio_set,1,0,3<<13);
    for(int fd=3;fd<4096;fd++)close(fd);
}
static int host_roots_inaccessible(void)
{
    struct stat own; if(stat("/",&own))return 0;
    DIR *proc=opendir("/proc");if(!proc)return 0;
    struct dirent *entry;int safe=1;
    while((entry=readdir(proc))) {
        if(entry->d_name[0]<'0' || entry->d_name[0]>'9')continue;
        char path[320];snprintf(path,sizeof(path),"/proc/%s/root",entry->d_name);
        int fd=open(path,O_RDONLY|O_DIRECTORY|O_CLOEXEC);
        if(fd<0)continue;
        struct stat other;
        if(fstat(fd,&other) || other.st_dev!=own.st_dev || other.st_ino!=own.st_ino) {
            fprintf(stderr,"Refusing reachable foreign process root: %s\n",path);safe=0;
        }
        close(fd);if(!safe)break;
    }
    closedir(proc);return safe;
}
static int self_test(void)
{
    struct stat st;
    int fd=open("/sys/rr-host-write-test",O_WRONLY|O_CREAT|O_CLOEXEC,0600);
    int sys_ro=fd<0 && errno==EROFS;if(fd>=0)close(fd);
    int no_host=host_roots_inaccessible() && lstat("/dev/block",&st)<0;
    errno=0;int mount_denied=mount("none","/sys","tmpfs",0,NULL)<0 && errno==EPERM;
    errno=0;int netlink=socket(AF_NETLINK,SOCK_DGRAM,15);int netlink_denied=netlink<0 && errno==EPERM;
    if(netlink>=0)close(netlink);
    errno=0;int signals_denied=kill(getppid(),0)<0 && errno==EPERM;
    printf("RR_PMOS_SANDBOX=sys_ro:%d,no_host_devices_or_proc:%d,mount_denied:%d,netlink_denied:%d,signals_denied:%d\n",
        sys_ro,no_host,mount_denied,netlink_denied,signals_denied);
    return sys_ro&&no_host&&mount_denied&&netlink_denied&&signals_denied?0:2;
}
static int signal_namespace(ino_t owned,int signal_number)
{
    DIR *proc=opendir("/proc");if(!proc)return -1;
    struct dirent *entry;int found=0;
    while((entry=readdir(proc))) {
        if(entry->d_name[0]<'0' || entry->d_name[0]>'9')continue;
        pid_t pid=(pid_t)atoi(entry->d_name);if(pid<=1 || pid==getpid())continue;
        char path[320];snprintf(path,sizeof(path),"/proc/%s/ns/mnt",entry->d_name);
        struct stat st;
        if(!stat(path,&st) && st.st_ino==owned) {found++;if(signal_number)kill(pid,signal_number);}
    }
    closedir(proc);return found;
}
static volatile sig_atomic_t interrupted;
static void request_stop(int signal_number) { interrupted=signal_number; }
int main(int argc,char **argv)
{
    if(argc<3 || geteuid()!=0) {fputs("Usage (root): pmos-sandbox /data/local/ROOT COMMAND [ARGS...]\n",stderr);return 2;}
    char root[PATH_MAX];struct stat st;
    if(!realpath(argv[1],root) || strncmp(root,"/data/local/",12) ||
       lstat(argv[1],&st) || !S_ISDIR(st.st_mode) || st.st_uid) {
        fputs("Refusing an invalid or non-root-owned build directory.\n",stderr);return 2;
    }
    int ready[2],ack[2];if(pipe2(ready,O_CLOEXEC) || pipe2(ack,O_CLOEXEC))fail("Create supervisor handshake");
    pid_t pid=fork();if(pid<0)fail("Fork build supervisor");
    if(!pid) {
        close(ready[0]);close(ack[1]);
        private_mounts(root);
        char byte='R';if(write(ready[1],&byte,1)!=1 || read(ack[0],&byte,1)!=1)fail("Confirm owned build namespace");
        close(ready[1]);close(ack[0]);
        restrict_process();
        if(!strcmp(argv[2],"--self-test"))return self_test();
        if(!host_roots_inaccessible())return 2;
        unsetenv("LD_PRELOAD");unsetenv("LD_LIBRARY_PATH");unsetenv("PREFIX");unsetenv("TMPDIR");
        setenv("PATH","/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",1);
        setenv("HOME","/root",1);setenv("LC_ALL","C",1);
        execvp(argv[2],argv+2);fail("Execute isolated package command");
    }
    close(ready[1]);close(ack[0]);char byte;
    int namespace_fd=-1;struct stat owned={0},parent={0};
    if(read(ready[0],&byte,1)==1) {
        char path[64];snprintf(path,sizeof(path),"/proc/%d/ns/mnt",pid);
        namespace_fd=open(path,O_RDONLY|O_CLOEXEC);
        if(namespace_fd<0 || fstat(namespace_fd,&owned) || stat("/proc/self/ns/mnt",&parent) || owned.st_ino==parent.st_ino) {
            kill(pid,SIGKILL);fail("Verify private build namespace ownership");
        }
        if(write(ack[1],&byte,1)!=1)fail("Release build namespace handshake");
    }
    close(ready[0]);close(ack[1]);
    struct sigaction action={0};action.sa_handler=request_stop;sigemptyset(&action.sa_mask);
    sigaction(SIGTERM,&action,NULL);sigaction(SIGINT,&action,NULL);
    int status;
    while(waitpid(pid,&status,0)<0) {
        if(errno!=EINTR)fail("Wait for isolated package command");
        if(interrupted)kill(pid,SIGTERM);
    }
    if(namespace_fd>=0) {
        /* Restricted children cannot signal even a daemon they started.
           Reap every remaining process in this exact, held-open namespace
           before releasing its filesystem and any deferred image mapping. */
        if(signal_namespace(owned.st_ino,SIGTERM)>0)usleep(100000);
        for(int i=0;i<20 && signal_namespace(owned.st_ino,SIGKILL)>0;i++)usleep(100000);
        int remaining=signal_namespace(owned.st_ino,0);close(namespace_fd);
        if(remaining!=0) {fputs("Isolated package processes remain busy.\n",stderr);return 2;}
    }
    return WIFEXITED(status)?WEXITSTATUS(status):128+WTERMSIG(status);
}
