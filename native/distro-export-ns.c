/* SPDX-License-Identifier: GPL-3.0-or-later */
#define _GNU_SOURCE
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/magic.h>
#include <sched.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <sys/vfs.h>
#include <unistd.h>

/* Pin each namespace before inspecting or entering it. A disappearing PID
   must not turn a successful unmount into a fatal nsenter error. The parent
   never changes its namespace, root, propagation or current directory. */
struct identity { dev_t dev; ino_t ino; };
static int numeric(const char *s)
{
    if(!*s)return 0;
    for(;*s;s++)if(*s<'0'||*s>'9')return 0;
    return 1;
}
static int android_user(int proc,unsigned long user)
{
    int fd=openat(proc,"status",O_RDONLY|O_CLOEXEC);
    if(fd<0)return 0;
    FILE *stream=fdopen(fd,"re");if(!stream) {close(fd);return 0;}
    char line[256];unsigned long uid;int allowed=0;
    while(fgets(line,sizeof(line),stream))if(sscanf(line,"Uid: %lu",&uid)==1) {
        allowed=uid<10000 || uid/100000==user;break;
    }
    fclose(stream);return allowed;
}
int main(int argc,char **argv)
{
    if(argc!=10 || geteuid()!=0 || (strcmp(argv[1],"publish") && strcmp(argv[1],"unmount")) ||
       !numeric(argv[6]) || !numeric(argv[8]) || !numeric(argv[9])) {
        fputs("Usage (root): distro-export-ns publish|unmount CONTROL ID TARGET FOLDER USER HOME UID GID\n",stderr);return 2;
    }
    char *end;errno=0;unsigned long user=strtoul(argv[6],&end,10);
    if(errno || *end || user>21474)return 2;
    struct stat script,android_root;
    if(lstat(argv[2],&script) || !S_ISREG(script.st_mode) || script.st_uid || (script.st_mode&022) ||
       stat("/",&android_root)) {fputs("Invalid root-owned export controller.\n",stderr);return 2;}
    int publishing=!strcmp(argv[1],"publish"),source=-1,home=-1;
    char cookie[96]="",nonce[33]="";
    if(publishing) {
        struct statfs filesystem;
        source=open(argv[4],O_PATH|O_DIRECTORY|O_CLOEXEC|O_NOFOLLOW);
        if(source<0 || fstatfs(source,&filesystem) || filesystem.f_type!=FUSE_SUPER_MAGIC) {
            fputs("The global shared folder is not a FUSE export.\n",stderr);if(source>=0)close(source);return 2;
        }
        /* Android's storage FUSE can forward the view with different device
           and inode numbers. A temporary nonce proves it is the same home
           without inspecting or replacing any existing user file. */
        unsigned char random[16];int entropy=open("/dev/urandom",O_RDONLY|O_CLOEXEC);
        ssize_t got=entropy<0?-1:read(entropy,random,sizeof(random));if(entropy>=0)close(entropy);
        if(got!=(ssize_t)sizeof(random)) {close(source);return 2;}
        for(size_t i=0;i<sizeof(random);i++)snprintf(nonce+2*i,3,"%02x",random[i]);
        snprintf(cookie,sizeof(cookie),".rr-helper-view-check-%s",nonce);
        int check=openat(source,cookie,O_WRONLY|O_CREAT|O_EXCL|O_NOFOLLOW|O_CLOEXEC,0600);
        if(check<0) {perror("Shared-folder visibility check");close(source);return 2;}
        ssize_t written=write(check,nonce,32);close(check);
        if(written!=32) {unlinkat(source,cookie,0);close(source);return 2;}
        home=open(argv[7],O_PATH|O_DIRECTORY|O_CLOEXEC|O_NOFOLLOW);
        char verified[32];int probe=home<0?-1:openat(home,cookie,O_RDONLY|O_CLOEXEC|O_NOFOLLOW);
        ssize_t n=probe<0?-1:read(probe,verified,sizeof(verified));if(probe>=0)close(probe);
        if(n!=32 || memcmp(verified,nonce,32)) {
            fputs("The shared folder no longer matches the selected Linux home.\n",stderr);
            unlinkat(source,cookie,0);close(source);if(home>=0)close(home);return 2;
        }
    }
    DIR *proc=opendir("/proc");if(!proc) {if(source>=0) {unlinkat(source,cookie,0);close(source);}return 2;}
    struct identity *seen=calloc(4096,sizeof(*seen));
    if(!seen) {closedir(proc);if(source>=0) {unlinkat(source,cookie,0);close(source);}return 2;}
    size_t count=0;int result=0;
    struct dirent *entry;
    while((entry=readdir(proc))) {
        if(!numeric(entry->d_name))continue;
        int process=openat(dirfd(proc),entry->d_name,O_RDONLY|O_DIRECTORY|O_CLOEXEC);
        if(process<0)continue;
        int ns=openat(process,"ns/mnt",O_RDONLY|O_CLOEXEC);
        struct stat identity;
        if(ns<0 || fstat(ns,&identity)) {if(ns>=0)close(ns);close(process);continue;}
        size_t i;for(i=0;i<count;i++)if(seen[i].dev==identity.st_dev && seen[i].ino==identity.st_ino)break;
        if(i<count) {close(ns);close(process);continue;}
        if(publishing) {
            /* Export into Android storage views, never into a Linux guest's
               root, and never publish one user's home into another user. */
            struct stat root;
            int root_fd=openat(process,"root",O_PATH|O_DIRECTORY|O_CLOEXEC);
            int allowed=root_fd>=0 && !fstat(root_fd,&root) && root.st_dev==android_root.st_dev &&
                        root.st_ino==android_root.st_ino && android_user(process,user);
            if(root_fd>=0)close(root_fd);
            if(!allowed) {close(ns);close(process);continue;}
        }
        close(process);
        if(count==4096) {fputs("Too many mount namespaces.\n",stderr);close(ns);result=2;break;}
        seen[count++]=(struct identity){identity.st_dev,identity.st_ino};
        pid_t child=fork();
        if(!child) {
            if(setns(ns,CLONE_NEWNS) || chdir("/")) {perror("Enter pinned export namespace");_exit(2);}
            close(ns);
            /* Absolute /storage symlinks must not redirect a /proc/1/root
               path into the app's own empty view. Carry the actual mount. */
            if(home>=0 && (dup2(home,7)<0 || fcntl(7,F_SETFD,0)))_exit(2);
            execl("/system/bin/sh","sh",argv[2],argv[3],argv[1],argv[4],argv[5],argv[6],
                  source>=0?"/proc/self/fd/7":"",cookie,nonce,argv[8],argv[9],(char *)NULL);
            perror("Export namespace controller");_exit(2);
        }
        close(ns);
        if(child<0) {perror("Export namespace child");result=2;break;}
        int status=0;pid_t waited;
        do {waited=waitpid(child,&status,0);}while(waited<0 && errno==EINTR);
        if(waited<0 || !WIFEXITED(status) || WEXITSTATUS(status)) {
            fprintf(stderr,"Could not %s the shared folder in mount namespace %llu.\n",argv[1],
                    (unsigned long long)identity.st_ino);
            result=2; /* Still clean/check the remaining namespaces. */
        }
    }
    free(seen);closedir(proc);
    if(source>=0) {if(unlinkat(source,cookie,0)) {perror("Remove visibility check");result=2;}close(source);}
    if(home>=0)close(home);
    return result;
}
