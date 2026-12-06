/* SPDX-License-Identifier: GPL-3.0-or-later */
#define _GNU_SOURCE
#include <dirent.h>
#include <errno.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

/* Read /proc in one process. Never send a signal or unmount a filesystem. */
static char tree[PATH_MAX];
static size_t tree_len;
static struct stat tree_stat;
static int have_identity;

static int numeric(const char *name)
{
    if (!*name) return 0;
    for (; *name; ++name) if (*name < '0' || *name > '9') return 0;
    return 1;
}

static int in_tree(const char *path)
{
    if (strncmp(path, tree, tree_len)) return 0;
    return !path[tree_len] || path[tree_len] == '/' ||
           !strcmp(path + tree_len, " (deleted)");
}

static int link_in_tree(const char *path)
{
    char target[PATH_MAX];
    ssize_t len = readlink(path, target, sizeof(target) - 1);
    if (len < 0) return errno == EACCES || errno == EPERM ? -1 : 0;
    if ((size_t)len >= sizeof(target) - 1) return -1;
    target[len] = 0;
    return in_tree(target);
}

static int report(pid_t pid, const char *kind)
{
    char path[80], name[128] = "process";
    snprintf(path, sizeof(path), "/proc/%ld/comm", (long)pid);
    FILE *stream = fopen(path, "re");
    if (stream) {
        if (!fgets(name, sizeof(name), stream)) strcpy(name, "process");
        fclose(stream);
    }
    name[strcspn(name, "\r\n")] = 0;
    printf("Process %ld (%s) still holds this distro: %s. Close it before continuing.\n",
           (long)pid, name, kind);
    return 3;
}

static int inspect_error(pid_t pid)
{
    printf("Cannot inspect process %ld to verify that this distro is idle.\n", (long)pid);
    return 2;
}

static int inspect(pid_t pid)
{
    static const char *links[] = {"root", "cwd", "exe"};
    char path[PATH_MAX];
    struct stat st;
    size_t index;

    for (index = 0; index < sizeof(links)/sizeof(links[0]); ++index) {
        snprintf(path, sizeof(path), "/proc/%ld/%s", (long)pid, links[index]);
        int result = link_in_tree(path);
        if (result < 0) return inspect_error(pid);
        if (result) return report(pid, links[index]);
        if (index == 0 && have_identity && !stat(path, &st) &&
            st.st_dev == tree_stat.st_dev && st.st_ino == tree_stat.st_ino)
            return report(pid, "chroot root");
    }
    snprintf(path, sizeof(path), "/proc/%ld/fd", (long)pid);
    DIR *fds = opendir(path);
    if (!fds) {
        if (errno == EACCES || errno == EPERM) return inspect_error(pid);
    } else {
        struct dirent *entry;
        while ((entry = readdir(fds))) {
            if (!numeric(entry->d_name)) continue;
            snprintf(path, sizeof(path), "/proc/%ld/fd/%s", (long)pid, entry->d_name);
            int result = link_in_tree(path);
            if (result) {
                closedir(fds);
                return result < 0 ? inspect_error(pid) : report(pid, "an open file");
            }
        }
        closedir(fds);
    }
    snprintf(path, sizeof(path), "/proc/%ld/maps", (long)pid);
    FILE *maps = fopen(path, "re");
    if (!maps) {
        if (errno == EACCES || errno == EPERM) return inspect_error(pid);
    } else {
        char *line = NULL;
        size_t capacity = 0;
        while (getline(&line, &capacity, maps) >= 0) {
            char *name = strchr(line, '/');
            if (!name) continue;
            name[strcspn(name, "\r\n")] = 0;
            if (in_tree(name)) {
                free(line); fclose(maps);
                return report(pid, "a mapped file");
            }
        }
        int failed = ferror(maps);
        free(line); fclose(maps);
        if (failed) return inspect_error(pid);
    }
    return 0;
}

int main(int argc, char **argv)
{
    if (argc != 2 || argv[1][0] != '/' || strlen(argv[1]) >= sizeof(tree)) {
        fputs("Usage: distro-probe ABSOLUTE_DISTRO_FOLDER\n", stderr);
        return 2;
    }
    strcpy(tree, argv[1]);
    tree_len = strlen(tree);
    while (tree_len > 1 && tree[tree_len - 1] == '/') tree[--tree_len] = 0;
    have_identity = stat(tree, &tree_stat) == 0;
    if (!have_identity && errno != ENOENT && errno != ENOTDIR) {
        fputs("Cannot inspect the distro folder.\n", stdout);
        return 2;
    }
    DIR *proc = opendir("/proc");
    if (!proc) return 2;
    struct dirent *entry;
    int result = 0;
    while ((entry = readdir(proc))) {
        if (!numeric(entry->d_name)) continue;
        pid_t pid = (pid_t)strtol(entry->d_name, NULL, 10);
        if (pid == getpid()) continue;
        result = inspect(pid);
        if (result) break;
    }
    closedir(proc);
    return result;
}
