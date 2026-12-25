#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <linux/landlock.h>
#include <signal.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/prctl.h>
#include <sys/resource.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>

#ifndef LANDLOCK_CREATE_RULESET_VERSION
#define LANDLOCK_CREATE_RULESET_VERSION (1U << 0)
#endif

#ifndef LANDLOCK_ACCESS_FS_REFER
#define LANDLOCK_ACCESS_FS_REFER (1ULL << 13)
#endif

#ifndef LANDLOCK_ACCESS_FS_TRUNCATE
#define LANDLOCK_ACCESS_FS_TRUNCATE (1ULL << 14)
#endif

#ifndef LANDLOCK_ACCESS_NET_BIND_TCP
#define LANDLOCK_ACCESS_NET_BIND_TCP (1ULL << 0)
#endif

struct cs3_ruleset_attr {
    uint64_t handled_access_fs;
    uint64_t handled_access_net;
};

static inline int sys_landlock_create_ruleset(const struct cs3_ruleset_attr *attr, size_t size, uint32_t flags) {
    return (int)syscall(SYS_landlock_create_ruleset, attr, size, flags);
}

static inline int sys_landlock_add_rule(int ruleset_fd, enum landlock_rule_type type, const void *rule_attr, uint32_t flags) {
    return (int)syscall(SYS_landlock_add_rule, ruleset_fd, type, rule_attr, flags);
}

static inline int sys_landlock_restrict_self(int ruleset_fd, uint32_t flags) {
    return (int)syscall(SYS_landlock_restrict_self, ruleset_fd, flags);
}

typedef struct {
    const char *path;
    bool read_only;
    bool allow_exec;
} PathGrant;

static uint64_t file_access_mask(uint64_t dir_mask) {
    uint64_t file_only = LANDLOCK_ACCESS_FS_EXECUTE | LANDLOCK_ACCESS_FS_WRITE_FILE |
                         LANDLOCK_ACCESS_FS_READ_FILE | LANDLOCK_ACCESS_FS_TRUNCATE;
    return dir_mask & file_only;
}

static int apply_landlock(const PathGrant *grants, size_t grant_count, bool deny_tcp_bind) {
    int abi = sys_landlock_create_ruleset(NULL, 0, LANDLOCK_CREATE_RULESET_VERSION);
    if (abi < 0) {
        fprintf(stderr, "cs3-sandbox-launcher: Landlock unavailable (errno=%d)\n", errno);
        return -1;
    }

    uint64_t supported_fs = LANDLOCK_ACCESS_FS_EXECUTE |
                            LANDLOCK_ACCESS_FS_WRITE_FILE |
                            LANDLOCK_ACCESS_FS_READ_FILE |
                            LANDLOCK_ACCESS_FS_READ_DIR |
                            LANDLOCK_ACCESS_FS_REMOVE_DIR |
                            LANDLOCK_ACCESS_FS_REMOVE_FILE |
                            LANDLOCK_ACCESS_FS_MAKE_CHAR |
                            LANDLOCK_ACCESS_FS_MAKE_DIR |
                            LANDLOCK_ACCESS_FS_MAKE_REG |
                            LANDLOCK_ACCESS_FS_MAKE_SOCK |
                            LANDLOCK_ACCESS_FS_MAKE_FIFO |
                            LANDLOCK_ACCESS_FS_MAKE_BLOCK |
                            LANDLOCK_ACCESS_FS_MAKE_SYM;
    if (abi >= 2) {
        supported_fs |= LANDLOCK_ACCESS_FS_REFER;
    }
    if (abi >= 3) {
        supported_fs |= LANDLOCK_ACCESS_FS_TRUNCATE;
    }

    struct cs3_ruleset_attr attr = {0};
    attr.handled_access_fs = supported_fs;
    if (abi >= 4 && deny_tcp_bind) {
        attr.handled_access_net = LANDLOCK_ACCESS_NET_BIND_TCP;
    }

    size_t attr_size = (abi >= 4) ? sizeof(attr) : sizeof(uint64_t);
    int ruleset_fd = sys_landlock_create_ruleset(&attr, attr_size, 0);
    if (ruleset_fd < 0) {
        fprintf(stderr, "cs3-sandbox-launcher: landlock_create_ruleset failed (errno=%d)\n", errno);
        return -1;
    }

    uint64_t ro_dir_mask = LANDLOCK_ACCESS_FS_READ_FILE | LANDLOCK_ACCESS_FS_READ_DIR;
    uint64_t rw_dir_mask = ro_dir_mask |
                           LANDLOCK_ACCESS_FS_WRITE_FILE |
                           LANDLOCK_ACCESS_FS_REMOVE_DIR |
                           LANDLOCK_ACCESS_FS_REMOVE_FILE |
                           LANDLOCK_ACCESS_FS_MAKE_DIR |
                           LANDLOCK_ACCESS_FS_MAKE_REG |
                           LANDLOCK_ACCESS_FS_MAKE_SYM |
                           LANDLOCK_ACCESS_FS_TRUNCATE;
    rw_dir_mask &= supported_fs;
    ro_dir_mask &= supported_fs;

    for (size_t i = 0; i < grant_count; i++) {
        const char *p = grants[i].path;
        if (!p || !*p) continue;

        struct stat st;
        if (stat(p, &st) != 0) continue;

        int fd = open(p, O_PATH | O_CLOEXEC);
        if (fd < 0) continue;

        uint64_t allowed = grants[i].read_only ? ro_dir_mask : rw_dir_mask;
        if (grants[i].allow_exec) {
            allowed |= (LANDLOCK_ACCESS_FS_EXECUTE & supported_fs);
        }
        if (!S_ISDIR(st.st_mode)) {
            allowed = file_access_mask(allowed);
        }

        if (allowed != 0) {
            struct landlock_path_beneath_attr rule = {
                .allowed_access = allowed,
                .parent_fd = fd,
            };
            if (sys_landlock_add_rule(ruleset_fd, LANDLOCK_RULE_PATH_BENEATH, &rule, 0) != 0) {
                fprintf(stderr, "cs3-sandbox-launcher: landlock_add_rule failed for '%s' (errno=%d)\n", p, errno);
            }
        }
        close(fd);
    }

    if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) != 0) {
        fprintf(stderr, "cs3-sandbox-launcher: PR_SET_NO_NEW_PRIVS failed (errno=%d)\n", errno);
        close(ruleset_fd);
        return -1;
    }

    if (sys_landlock_restrict_self(ruleset_fd, 0) != 0) {
        fprintf(stderr, "cs3-sandbox-launcher: landlock_restrict_self failed (errno=%d)\n", errno);
        close(ruleset_fd);
        return -1;
    }

    close(ruleset_fd);
    return 0;
}

int main(int argc, char **argv) {
    if (argc < 4) {
        fprintf(stderr, "Usage: %s [--ro|--rx|--rw|--rwx PATH]... [--home PATH] [--tmp PATH] [--preload PATH] [--net-guard 0|1] [--net-bind-deny] -- <java> [args...]\n", argv[0]);
        return 2;
    }

    PathGrant *grants = calloc((size_t)argc + 2, sizeof(PathGrant));
    if (!grants) return 2;
    size_t grant_count = 0;

    const char *home_dir = NULL;
    const char *tmp_dir = NULL;
    const char *preload_path = NULL;
    const char *java_home_arg = NULL;
    const char *ld_lib_path_arg = NULL;
    bool deny_tcp_bind = true;
    bool enable_net_guard = true;

    int cmd_start = -1;
    for (int i = 1; i < argc; i++) {
        if (strcmp(argv[i], "--") == 0) {
            cmd_start = i + 1;
            break;
        } else if (strcmp(argv[i], "--ro") == 0 && i + 1 < argc) {
            grants[grant_count++] = (PathGrant){argv[++i], true, false};
        } else if (strcmp(argv[i], "--rx") == 0 && i + 1 < argc) {
            grants[grant_count++] = (PathGrant){argv[++i], true, true};
        } else if (strcmp(argv[i], "--rw") == 0 && i + 1 < argc) {
            grants[grant_count++] = (PathGrant){argv[++i], false, false};
        } else if (strcmp(argv[i], "--rwx") == 0 && i + 1 < argc) {
            grants[grant_count++] = (PathGrant){argv[++i], false, true};
        } else if (strcmp(argv[i], "--home") == 0 && i + 1 < argc) {
            home_dir = argv[++i];
        } else if (strcmp(argv[i], "--tmp") == 0 && i + 1 < argc) {
            tmp_dir = argv[++i];
        } else if (strcmp(argv[i], "--preload") == 0 && i + 1 < argc) {
            preload_path = argv[++i];
        } else if (strcmp(argv[i], "--java-home") == 0 && i + 1 < argc) {
            java_home_arg = argv[++i];
        } else if (strcmp(argv[i], "--ld-library-path") == 0 && i + 1 < argc) {
            ld_lib_path_arg = argv[++i];
        } else if (strcmp(argv[i], "--net-guard") == 0 && i + 1 < argc) {
            enable_net_guard = strcmp(argv[++i], "0") != 0;
        } else if (strcmp(argv[i], "--net-bind-deny") == 0) {
            deny_tcp_bind = true;
        } else {
            fprintf(stderr, "cs3-sandbox-launcher: Unknown argument: %s\n", argv[i]);
            free(grants);
            return 2;
        }
    }

    if (cmd_start <= 0 || cmd_start >= argc) {
        fprintf(stderr, "cs3-sandbox-launcher: Missing worker command after '--'\n");
        free(grants);
        return 2;
    }

    if (preload_path && *preload_path) {
        grants[grant_count++] = (PathGrant){preload_path, true, true};
    }

    // Kill worker immediately if host JVM dies unexpectedly.
    if (prctl(PR_SET_PDEATHSIG, SIGKILL) != 0) {
        fprintf(stderr, "cs3-sandbox-launcher: PR_SET_PDEATHSIG failed (errno=%d)\n", errno);
        free(grants);
        return 11;
    }
    if (prctl(PR_SET_DUMPABLE, 0) != 0) {
        fprintf(stderr, "cs3-sandbox-launcher: PR_SET_DUMPABLE failed (errno=%d)\n", errno);
        free(grants);
        return 11;
    }

    struct rlimit core_lim = {0, 0};
    setrlimit(RLIMIT_CORE, &core_lim);
    struct rlimit fsize_lim = {256ULL * 1024ULL * 1024ULL, 256ULL * 1024ULL * 1024ULL};
    setrlimit(RLIMIT_FSIZE, &fsize_lim);
    setpriority(PRIO_PROCESS, 0, 10);

    if (apply_landlock(grants, grant_count, deny_tcp_bind) != 0) {
        free(grants);
        return 11;
    }

    clearenv();
    setenv("PATH", "/usr/local/bin:/usr/bin:/bin", 1);
    setenv("LANG", "C.UTF-8", 1);
    setenv("LC_ALL", "C.UTF-8", 1);
    const char *resolved_home = (home_dir && *home_dir) ? home_dir : tmp_dir;
    if (resolved_home && *resolved_home) {
        setenv("HOME", resolved_home, 1);
        setenv("CS3_SANDBOX_HOME", resolved_home, 1);
    }
    if (tmp_dir && *tmp_dir) {
        setenv("TMPDIR", tmp_dir, 1);
        setenv("CS3_SANDBOX_TMP", tmp_dir, 1);
    }
    if (java_home_arg && *java_home_arg) {
        setenv("JAVA_HOME", java_home_arg, 1);
    }
    const char *effective_ld_lib_path = ld_lib_path_arg;
    const char *effective_ld_preload = preload_path;
    char *allocated_ld_lib_path = NULL;
    char *allocated_preload_dir = NULL;
    if (preload_path && *preload_path && strpbrk(preload_path, " \t") != NULL) {
        // glibc ld.so splits LD_PRELOAD on whitespace; resolve via LD_LIBRARY_PATH + bare filename when path has spaces.
        const char *slash = strrchr(preload_path, '/');
        if (slash && slash > preload_path && *(slash + 1) != '\0' && strpbrk(slash + 1, " \t") == NULL) {
            size_t dir_len = (size_t)(slash - preload_path);
            allocated_preload_dir = malloc(dir_len + 1);
            if (allocated_preload_dir) {
                memcpy(allocated_preload_dir, preload_path, dir_len);
                allocated_preload_dir[dir_len] = '\0';
                if (ld_lib_path_arg && *ld_lib_path_arg) {
                    size_t total_len = dir_len + 1 + strlen(ld_lib_path_arg) + 1;
                    allocated_ld_lib_path = malloc(total_len);
                    if (allocated_ld_lib_path) {
                        snprintf(allocated_ld_lib_path, total_len, "%s:%s", allocated_preload_dir, ld_lib_path_arg);
                        effective_ld_lib_path = allocated_ld_lib_path;
                    }
                } else {
                    effective_ld_lib_path = allocated_preload_dir;
                }
                effective_ld_preload = slash + 1;
            }
        }
    }
    if (effective_ld_lib_path && *effective_ld_lib_path) {
        setenv("LD_LIBRARY_PATH", effective_ld_lib_path, 1);
    }
    setenv("CS3_SANDBOX_ACTIVE", "1", 1);
    setenv("CS3_SANDBOX_NET_GUARD", enable_net_guard ? "1" : "0", 1);
    if (effective_ld_preload && *effective_ld_preload) {
        setenv("LD_PRELOAD", effective_ld_preload, 1);
    }
    free(allocated_ld_lib_path);
    free(allocated_preload_dir);

    free(grants);
    execv(argv[cmd_start], &argv[cmd_start]);
    fprintf(stderr, "cs3-sandbox-launcher: execv('%s') failed (errno=%d)\n", argv[cmd_start], errno);
    return 127;
}
