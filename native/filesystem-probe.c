/* SPDX-License-Identifier: LGPL-2.1-or-later */
#define _GNU_SOURCE
#include <blkid/blkid.h>
#include <fcntl.h>
#include <inttypes.h>
#include <errno.h>
#include <dirent.h>
#include <linux/fs.h>
#include <linux/loop.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/file.h>
#include <sys/ioctl.h>
#include <sys/mount.h>
#include <sys/sysmacros.h>
#include <unistd.h>

/* Read signatures and partition tables only. Never mount or write to the input. */
static void field(const char *prefix, const char *key, const char *value)
{
    printf("%s%s\t", prefix, key);
    if (value) for (const unsigned char *p=(const unsigned char *)value; *p; ++p)
        putchar(*p<32 || *p==127 ? ' ' : *p);
    putchar('\n');
}
static void number(const char *prefix, const char *key, uint64_t value)
{
    char text[32]; snprintf(text,sizeof(text),"%"PRIu64,value); field(prefix,key,text);
}
static int superblock(int fd, uint64_t offset, uint64_t size, const char *prefix)
{
    blkid_probe p=blkid_new_probe(); if (!p) return -1;
    int status=blkid_probe_set_device(p,fd,offset,size);
    blkid_probe_enable_partitions(p,0);
    blkid_probe_enable_superblocks(p,1);
    blkid_probe_set_superblocks_flags(p,BLKID_SUBLKS_TYPE|BLKID_SUBLKS_UUID|BLKID_SUBLKS_LABEL);
    if (!status) status=blkid_do_safeprobe(p);
    if (!status) {
        const char *value;
        const char *keys[]={"TYPE","UUID","LABEL"};
        for (size_t i=0;i<3;i++) if (!blkid_probe_lookup_value(p,keys[i],&value,NULL)) field(prefix,keys[i],value);
    } else if (status==-2) field(prefix,"TYPE","ambiguous");
    blkid_free_probe(p); return status;
}
static int unsigned_number(const char *text, uint64_t *value)
{
    char *end; errno=0;
    if (!*text || *text=='-') return -1;
    *value=strtoull(text,&end,10);
    return errno || *end ? -1:0;
}
static int same_image(int fd, const struct stat *parent, uint64_t offset, uint64_t size)
{
    struct loop_info64 info;
    if (ioctl(fd,LOOP_GET_STATUS64,&info)) return 0;
    return info.lo_offset==offset && info.lo_sizelimit==size &&
        info.lo_device==(uint64_t)parent->st_dev && info.lo_inode==(uint64_t)parent->st_ino &&
        (!S_ISBLK(parent->st_mode) || info.lo_rdevice==(uint64_t)parent->st_rdev);
}
static int image_loop(const struct stat *parent,uint64_t offset,uint64_t size,char *path,size_t length)
{
    DIR *dir=opendir("/sys/class/block"); if (!dir) return -1;
    struct dirent *entry; int found=0;
    while ((entry=readdir(dir))) {
        if (strncmp(entry->d_name,"loop",4) || !entry->d_name[4]) continue;
        char candidate[320]; snprintf(candidate,sizeof(candidate),"/dev/block/%s",entry->d_name);
        int fd=open(candidate,O_RDONLY|O_CLOEXEC|O_NOFOLLOW);
        if (fd<0) continue;
        int match=same_image(fd,parent,offset,size);close(fd);
        if (match) { if (found++) { closedir(dir); errno=EBUSY;return -1; } snprintf(path,length,"%s",candidate); }
    }
    closedir(dir);return found;
}
/* A loop owns only the selected inner partition. AUTOCLEAR releases it after
   the last private mount/session closes, including after a launcher crash. */
static int image_command(int argc,char **argv)
{
    int mounting=!strcmp(argv[1],"--image-mount"),device=!strcmp(argv[1],"--image-device");
    uint64_t offset,size;
    if ((mounting ? argc!=8 : device ? argc!=6 : argc!=5) ||
        unsigned_number(argv[3],&offset) || unsigned_number(argv[4],&size) ||
        !offset || !size || offset%512 || size%512 || offset>INT64_MAX || size>INT64_MAX-offset) return 2;
    int writable=mounting && !strcmp(argv[7],"rw");
    if (mounting && strcmp(argv[7],"ro") && !writable) return 2;
    int parent_fd=open(argv[2],(writable?O_RDWR:O_RDONLY)|O_CLOEXEC|O_NOFOLLOW);
    struct stat parent;uint64_t bytes;
    if (parent_fd<0 || fstat(parent_fd,&parent)) { perror("Image device");if(parent_fd>=0)close(parent_fd);return 2; }
    if (S_ISBLK(parent.st_mode)) {
        if(ioctl(parent_fd,BLKGETSIZE64,&bytes)) {close(parent_fd);return 2;}
    } else if(S_ISREG(parent.st_mode)) bytes=parent.st_size;
    else {close(parent_fd);return 2;}
    if(offset>bytes || size>bytes-offset) {close(parent_fd);return 2;}
    int lock=-1;
    if(mounting) {
        lock=open("/data/local/tmp/.rr-helper-image.lock",O_CREAT|O_RDWR|O_CLOEXEC|O_NOFOLLOW,0600);
        if(lock<0 || flock(lock,LOCK_EX)) {close(parent_fd);if(lock>=0)close(lock);return 2;}
    }
    char path[320];int found=image_loop(&parent,offset,size,path,sizeof(path));int result=2,loop_fd=-1;
    if(found<0)goto done;
    if(!mounting) {
        if(found) {
            struct stat loop,target;
            if(!device || (!stat(path,&loop) && !stat(argv[5],&target) && target.st_dev==loop.st_rdev)) {
                puts(path);result=0;
            }
        }
        goto done;
    }
    const char *type=argv[6],*options="";unsigned long flags=MS_NODEV|MS_NOSUID;
    if(!strcmp(type,"ext4") || !strcmp(type,"ext3"))options=writable?"":"noload";
    else if(!strcmp(type,"btrfs"))options=writable?"":"nologreplay";
    else if(!strcmp(type,"f2fs") || !strcmp(type,"xfs"))options=writable?"":"norecovery";
    else if(strcmp(type,"ext2"))goto done;
    if(!writable)flags|=MS_RDONLY;
    if(!found) {
        int control=open("/dev/block/loop-control",O_RDWR|O_CLOEXEC);
        if(control<0)control=open("/dev/loop-control",O_RDWR|O_CLOEXEC);
        if(control<0)goto done;
        int index=ioctl(control,LOOP_CTL_GET_FREE);close(control);if(index<0)goto done;
        snprintf(path,sizeof(path),"/dev/block/loop%d",index);
        loop_fd=open(path,O_RDWR|O_CLOEXEC|O_NOFOLLOW);if(loop_fd<0)goto done;
        if(ioctl(loop_fd,LOOP_SET_FD,parent_fd))goto done;
        struct loop_info64 info={0};info.lo_offset=offset;info.lo_sizelimit=size;
        info.lo_flags=LO_FLAGS_AUTOCLEAR|(writable?0:LO_FLAGS_READ_ONLY);
        if(ioctl(loop_fd,LOOP_SET_STATUS64,&info)) {ioctl(loop_fd,LOOP_CLR_FD,0);goto done;}
    } else {
        loop_fd=open(path,O_RDONLY|O_CLOEXEC|O_NOFOLLOW);
        if(loop_fd<0 || !same_image(loop_fd,&parent,offset,size))goto done;
    }
    if(mount(path,argv[5],type,flags,options)) {perror("Linux image mount");goto done;}
    puts(path);result=0;
done:
    if(mounting && result && errno)perror("Linux image mapping");
    if(loop_fd>=0)close(loop_fd);
    if(lock>=0)close(lock);
    close(parent_fd);return result;
}
int main(int argc,char **argv)
{
    if(argc>1 && (!strcmp(argv[1],"--image-mount") || !strcmp(argv[1],"--image-device") || !strcmp(argv[1],"--image-loop")))return image_command(argc,argv);
    if (argc!=2) return 2;
    int fd=open(argv[1],O_RDONLY|O_CLOEXEC|O_NOFOLLOW); if (fd<0) { perror("Filesystem probe");return 2; }
    struct stat st;
    if (fstat(fd,&st) || (!S_ISBLK(st.st_mode) && !S_ISREG(st.st_mode))) { close(fd);return 2; }
    if (!superblock(fd,0,0,"")) { close(fd);return 0; }
    /* pmbootstrap images on vayu use 4096-byte logical sectors. Probe both,
       regardless of the Android block device's reported 512-byte sector size. */
    unsigned int sectors[]={512,4096}; int found=0;
    for (size_t s=0;s<2 && !found;s++) {
        blkid_probe p=blkid_new_probe();if (!p) break;
        if (blkid_probe_set_device(p,fd,0,0)) { blkid_free_probe(p);continue; }
        blkid_probe_set_sectorsize(p,sectors[s]);
        blkid_probe_enable_superblocks(p,0);blkid_probe_enable_partitions(p,1);
        blkid_probe_set_partitions_flags(p,BLKID_PARTS_ENTRY_DETAILS);
        blkid_partlist list=blkid_probe_get_partitions(p);
        blkid_parttable table=list?blkid_partlist_get_table(list):NULL;
        int count=list?blkid_partlist_numof_partitions(list):0;
        if (table && count>0 && count<=128) {
            field("","PTTYPE",blkid_parttable_get_type(table));number("","SECTOR_SIZE",sectors[s]);
            unsigned int emitted=0;
            for (int i=0;i<count;i++) {
                blkid_partition part=blkid_partlist_get_partition(list,i);
                if (!part || blkid_partition_is_extended(part)) continue;
                blkid_loff_t start=blkid_partition_get_start(part),length=blkid_partition_get_size(part);
                /* libblkid exposes partition ranges in 512-byte sectors. */
                if (start<=0 || length<=0 || (uint64_t)start>UINT64_MAX/512 || (uint64_t)length>UINT64_MAX/512) continue;
                uint64_t off=(uint64_t)start*512,bytes=(uint64_t)length*512;
                uint64_t device_size=blkid_probe_get_size(p);
                if (off>device_size || bytes>device_size-off) continue;
                char prefix[32];snprintf(prefix,sizeof(prefix),"part%u.",++emitted);
                number(prefix,"OFFSET",off);number(prefix,"SIZE",bytes);
                field(prefix,"NAME",blkid_partition_get_name(part));
                superblock(fd,off,bytes,prefix);
            }
            number("","PARTS",emitted);found=1;
        }
        blkid_free_probe(p);
    }
    if (!found) field("","TYPE","unknown");
    close(fd);return 0;
}
