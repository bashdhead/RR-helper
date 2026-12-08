/* SPDX-License-Identifier: GPL-3.0-or-later */
#define _GNU_SOURCE
#include <ctype.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

/* Read guest account metadata without executing its binaries or interpreting
   its configuration as shell code. Resolve symlinks relative to the guest,
   including absolute symlinks, through pinned directory descriptors. */
static int blocked(const char *path)
{
    static const char *names[]={"/proc","/sys","/dev","/sdcard","/storage","/mnt","/media","/data"};
    for(size_t i=0;i<sizeof(names)/sizeof(names[0]);i++) {
        size_t n=strlen(names[i]);
        if(!strncmp(path,names[i],n) && (!path[n] || path[n]=='/'))return 1;
    }
    return 0;
}
static int normalise(const char *input,char output[PATH_MAX])
{
    if(input[0]!='/' || strlen(input)>=PATH_MAX)return -1;
    char copy[PATH_MAX];strcpy(copy,input);output[0]=0;
    char *rest=copy,*part;
    while((part=strsep(&rest,"/"))) {
        if(!*part || !strcmp(part,"."))continue;
        if(!strcmp(part,"..")) {
            char *slash=strrchr(output,'/');if(!slash)return -1;*slash=0;continue;
        }
        for(const unsigned char *s=(const unsigned char *)part;*s;s++)if(*s<32 || *s==127)return -1;
        if(strlen(output)+strlen(part)+2>=PATH_MAX)return -1;
        strcat(output,"/");strcat(output,part);
    }
    if(!*output)strcpy(output,"/");
    return blocked(output)?-1:0;
}
static int guest_open(int root,const char *path,int directory,char resolved[PATH_MAX])
{
    char canonical[PATH_MAX];
    if(normalise(path,canonical))return -1;
    for(unsigned links=0;links<=40;links++) {
        char walk[PATH_MAX],prefix[PATH_MAX]="";strcpy(walk,canonical);
        char *remaining=walk+1,*part;int parent=dup(root),restart=0;
        if(parent<0)return -1;
        if(!strcmp(canonical,"/")) {close(parent);return -1;}
        while((part=strsep(&remaining,"/"))) {
            struct stat st;
            if(fstatat(parent,part,&st,AT_SYMLINK_NOFOLLOW)) {close(parent);return -1;}
            if(S_ISLNK(st.st_mode)) {
                char target[PATH_MAX],expanded[PATH_MAX];
                ssize_t n=readlinkat(parent,part,target,sizeof(target)-1);close(parent);
                if(n<=0 || (size_t)n>=sizeof(target)-1)return -1;
                target[n]=0;
                int count=snprintf(expanded,sizeof(expanded),"%s%s%s%s%s",
                    target[0]=='/'?"":prefix,target[0]=='/'?"":"/",target,
                    remaining?"/":"",remaining?remaining:"");
                if(count<0 || (size_t)count>=sizeof(expanded) || normalise(expanded,canonical))return -1;
                restart=1;break;
            }
            int last=!remaining;
            int flags=O_RDONLY|O_NOFOLLOW|O_CLOEXEC|O_NONBLOCK;
            if(!last || directory)flags|=O_DIRECTORY;
            int next=openat(parent,part,flags);close(parent);parent=next;
            if(parent<0)return -1;
            if(last) {strcpy(resolved,canonical);return parent;}
            strcat(prefix,"/");strcat(prefix,part);
        }
        if(!restart) {close(parent);return -1;}
    }
    errno=ELOOP;return -1;
}
static int name_ok(const char *name)
{
    if(!*name || strlen(name)>64 || (!isalpha((unsigned char)*name) && *name!='_'))return 0;
    for(const unsigned char *s=(const unsigned char *)name;*s;s++)
        if(!isalnum(*s) && *s!='_' && *s!='-' && *s!='.')return 0;
    return 1;
}
static int identifier(const char *s,uint32_t *value)
{
    if(!*s)return -1;
    for(const char *p=s;*p;p++)if(*p<'0'||*p>'9')return -1;
    char *end;errno=0;unsigned long long n=strtoull(s,&end,10);
    if(errno || *end || n>UINT32_MAX)return -1;
    *value=(uint32_t)n;return 0;
}
struct home {char name[65],path[PATH_MAX];uint32_t uid,gid;};
int main(int argc,char **argv)
{
    if(argc!=2 || geteuid()!=0 || argv[1][0]!='/') {
        fputs("Usage (root): distro-homes ABSOLUTE_LINUX_ROOT\n",stderr);return 2;
    }
    int root=open(argv[1],O_RDONLY|O_DIRECTORY|O_NOFOLLOW|O_CLOEXEC);
    if(root<0) {perror("Linux home root");return 2;}
    struct home *homes=calloc(129,sizeof(*homes));if(!homes) {close(root);return 2;}
    size_t count=0;char resolved[PATH_MAX];
    int home=guest_open(root,"/root",1,resolved);
    if(home>=0) {
        struct stat st;if(!fstat(home,&st)) {
            strcpy(homes[0].name,"root");strcpy(homes[0].path,resolved);
            homes[0].uid=st.st_uid;homes[0].gid=st.st_gid;count=1;
        }
        close(home);
    }
    int passwd=guest_open(root,"/etc/passwd",0,resolved);
    struct stat st;FILE *stream=NULL;int result=0;
    if(passwd>=0) {
        if(fstat(passwd,&st) || !S_ISREG(st.st_mode) || st.st_size>1048576) {close(passwd);result=2;}
        else {stream=fdopen(passwd,"re");if(!stream) {close(passwd);result=2;}}
    }
    if(stream) {
        char *line=NULL;size_t capacity=0;ssize_t n;
        while((n=getline(&line,&capacity,stream))>=0) {
            if(n>16384 || memchr(line,0,(size_t)n)) {result=2;break;}
            line[strcspn(line,"\r\n")]=0;
            if(!*line || *line=='#')continue;
            char *cursor=line,*fields[7];size_t i;
            for(i=0;i<7;i++) {fields[i]=strsep(&cursor,":");if(!fields[i])break;}
            if(i!=7 || cursor || !name_ok(fields[0]))continue;
            uint32_t uid,gid;
            if(identifier(fields[2],&uid) || identifier(fields[3],&gid))continue;
            if(!strcmp(fields[0],"root")) {
                if(count && !strcmp(homes[0].name,"root") && uid==0) {homes[0].uid=uid;homes[0].gid=gid;}continue;
            }
            /* pmbootstrap's main user has UID 10000; most chroots use 1000.
               Exclude system accounts, nobody and non-login service users. */
            if(uid<1000 || uid>=60000 || !*fields[6])continue;
            const char *shell=strrchr(fields[6],'/');shell=shell?shell+1:fields[6];
            if(!strcmp(shell,"nologin") || !strcmp(shell,"false") || !strcmp(shell,"sync") ||
               !strcmp(shell,"halt") || !strcmp(shell,"shutdown"))continue;
            for(i=0;i<count;i++)if(!strcmp(homes[i].name,fields[0]))break;
            if(i<count) {fputs("Duplicate Linux login account.\n",stderr);result=2;break;}
            home=guest_open(root,fields[5],1,resolved);if(home<0)continue;
            struct stat home_stat;
            int valid=!fstat(home,&home_stat);close(home);
            if(!valid)continue;
            if(count>=129) {fputs("Too many Linux user homes.\n",stderr);result=2;break;}
            strcpy(homes[count].name,fields[0]);strcpy(homes[count].path,resolved);
            homes[count].uid=uid;homes[count].gid=gid;count++;
        }
        if(ferror(stream))result=2;
        free(line);fclose(stream);
    }
    if(!count) {fputs("No existing Linux home folders were found.\n",stderr);result=2;}
    if(!result)for(size_t i=0;i<count;i++)
        printf("%s\t%s\t%u\t%u\n",homes[i].name,homes[i].path,homes[i].uid,homes[i].gid);
    free(homes);close(root);return result;
}
