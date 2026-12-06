/* SPDX-License-Identifier: LGPL-2.1-or-later */
#define _GNU_SOURCE
#include <blkid/blkid.h>
#include <fcntl.h>
#include <inttypes.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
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
int main(int argc,char **argv)
{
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
