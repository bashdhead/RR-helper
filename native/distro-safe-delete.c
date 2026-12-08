/* SPDX-License-Identifier: GPL-3.0-or-later */
#define _GNU_SOURCE
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <inttypes.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

/* Delete through pinned directory descriptors. Refuse every nested mount,
   including same-device bind mounts that a device-only walk would follow. */
static dev_t root_device;
static uint64_t root_mount;
static int preserve_lost_found;

static int mount_id(int fd, uint64_t *id)
{
    char path[80],line[256];
    snprintf(path,sizeof(path),"/proc/self/fdinfo/%d",fd);
    FILE *stream=fopen(path,"re");
    if(!stream)return -1;
    int found=0;unsigned long long value;
    while(fgets(line,sizeof(line),stream))
        if(sscanf(line,"mnt_id: %llu",&value)==1) { *id=value;found=1;break; }
    fclose(stream);
    if(!found || !*id) { errno=ENOTSUP;return -1; }
    return 0;
}

static int same_node(const struct stat *a,const struct stat *b)
{
    return a->st_dev==b->st_dev && a->st_ino==b->st_ino &&
           (a->st_mode&S_IFMT)==(b->st_mode&S_IFMT);
}

static int walk(int parent,int deleting,unsigned depth)
{
    if(depth>256) { errno=ELOOP;return -1; }
    int scan=openat(parent,".",O_RDONLY|O_DIRECTORY|O_NOFOLLOW|O_CLOEXEC);
    if(scan<0)return -1;
    DIR *directory=fdopendir(scan);
    if(!directory) { close(scan);return -1; }
    int result=0;
    for(;;) {
        errno=0;
        struct dirent *entry=readdir(directory);
        if(!entry) { if(errno)result=-1;break; }
        if(!strcmp(entry->d_name,".") || !strcmp(entry->d_name,".."))continue;
        struct stat before,pinned,current;
        if(fstatat(parent,entry->d_name,&before,AT_SYMLINK_NOFOLLOW)) { result=-1;break; }
        int is_directory=S_ISDIR(before.st_mode);
        int flags=O_CLOEXEC|O_NOFOLLOW|(is_directory?O_RDONLY|O_DIRECTORY:O_PATH);
        int child=openat(parent,entry->d_name,flags);
        if(child<0) { result=-1;break; }
        uint64_t mounted=0;
        if(fstat(child,&pinned) || !same_node(&before,&pinned)) {
            errno=ESTALE;result=-1;
        } else if(pinned.st_dev!=root_device || mount_id(child,&mounted) || mounted!=root_mount) {
            errno=EXDEV;result=-1;
        }
        int keep=preserve_lost_found && depth==0 && is_directory && !strcmp(entry->d_name,"lost+found");
        if(!result && !keep && is_directory && walk(child,deleting,depth+1))result=-1;
        if(!result && !keep && deleting) {
            if(fstatat(parent,entry->d_name,&current,AT_SYMLINK_NOFOLLOW) || !same_node(&pinned,&current)) {
                errno=ESTALE;result=-1;
            } else if(unlinkat(parent,entry->d_name,is_directory?AT_REMOVEDIR:0))result=-1;
        }
        int saved=errno;close(child);errno=saved;
        if(result) {
            fprintf(stderr,"Safe deletion refused at %s: %s\n",entry->d_name,strerror(errno));
            break;
        }
    }
    int saved=errno;closedir(directory);errno=saved;
    return result;
}

static int empty_after_delete(int parent)
{
    int scan=openat(parent,".",O_RDONLY|O_DIRECTORY|O_NOFOLLOW|O_CLOEXEC);
    if(scan<0)return -1;
    DIR *directory=fdopendir(scan);
    if(!directory) { close(scan);return -1; }
    int result=0;
    for(;;) {
        errno=0;struct dirent *entry=readdir(directory);
        if(!entry) { if(errno)result=-1;break; }
        if(!strcmp(entry->d_name,".") || !strcmp(entry->d_name,".."))continue;
        if(preserve_lost_found && !strcmp(entry->d_name,"lost+found"))continue;
        errno=EBUSY;result=-1;break;
    }
    int saved=errno;closedir(directory);errno=saved;return result;
}

int main(int argc,char **argv)
{
    if(argc!=5 || geteuid()!=0 || argv[2][0]!='/' ||
       (strcmp(argv[1],"check") && strcmp(argv[1],"delete")) ||
       (strcmp(argv[4],"0") && strcmp(argv[4],"1"))) {
        fputs("Usage (root): distro-safe-delete check|delete ROOT DEVICE:INODE KEEP_LOST_FOUND\n",stderr);
        return 2;
    }
    char *end;errno=0;uint64_t device=strtoull(argv[3],&end,10);
    if(errno || end==argv[3] || *end!=':')return 2;
    char *start=end+1;uint64_t inode=strtoull(start,&end,10);
    if(errno || end==start || *end || !inode)return 2;
    preserve_lost_found=!strcmp(argv[4],"1");
    int root=open(argv[2],O_RDONLY|O_DIRECTORY|O_NOFOLLOW|O_CLOEXEC);
    struct stat actual,process_root;
    if(root<0) { perror("Open deletion root");return 2; }
    if(fstat(root,&actual) || (uint64_t)actual.st_dev!=device || (uint64_t)actual.st_ino!=inode ||
       (!stat("/",&process_root) && same_node(&actual,&process_root))) {
        fputs("The deletion root changed or is the current operating-system root. Nothing was deleted.\n",stderr);
        close(root);return 2;
    }
    root_device=actual.st_dev;
    if(mount_id(root,&root_mount) || walk(root,0,0)) {
        perror("Cannot verify a single unmounted distro tree");close(root);return 2;
    }
    if(!strcmp(argv[1],"delete") && (walk(root,1,0) || empty_after_delete(root))) {
        perror("Distro deletion did not finish");close(root);return 2;
    }
    close(root);
    puts(!strcmp(argv[1],"check")?"RR_SAFE_DELETE_CHECK_OK":"RR_SAFE_DELETE_COMPLETE");
    return 0;
}
