/* SPDX-License-Identifier: GPL-3.0-or-later
 * New musl/GLib userspace on downstream Android kernels without faccessat2.
 * Handle only F_OK existence checks; never fabricate read/write/execute rights.
 * This DSO intentionally has no glibc dependency and resolves libc entrypoints
 * from the musl process into which it is loaded.
 */
#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <sys/syscall.h>
#include <unistd.h>

int faccessat(int fd,const char *path,int mode,int flags)
{
    if(mode==F_OK && !(flags&~(AT_EMPTY_PATH|AT_EACCESS|AT_SYMLINK_NOFOLLOW)) &&
       ((flags&AT_EACCESS) || (getuid()==geteuid() && getgid()==getegid()))) {
        /* newfstatat supports existence and symlink checks on old kernels.
           Matching IDs or AT_EACCESS preserve directory-search credentials;
           actual access-right checks continue through the original libc. */
        unsigned long stat_buffer[64];
        return (int)syscall(SYS_newfstatat,fd,path,stat_buffer,
                            flags&(AT_EMPTY_PATH|AT_SYMLINK_NOFOLLOW));
    }
    int (*original)(int,const char *,int,int)=dlsym(RTLD_NEXT,"faccessat");
    if(original)return original(fd,path,mode,flags);
    errno=ENOSYS;return -1;
}
