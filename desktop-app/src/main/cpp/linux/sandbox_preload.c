#define _GNU_SOURCE
#include <arpa/inet.h>
#include <dlfcn.h>
#include <errno.h>
#include <jni.h>
#include <linux/audit.h>
#include <linux/filter.h>
#include <linux/seccomp.h>
#include <netinet/in.h>
#include <pthread.h>
#include <sched.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/prctl.h>
#include <sys/socket.h>
#include <sys/syscall.h>
#include <sys/un.h>
#include <unistd.h>

#if defined(__x86_64__)
#define EXPECTED_AUDIT_ARCH AUDIT_ARCH_X86_64
#elif defined(__aarch64__)
#define EXPECTED_AUDIT_ARCH AUDIT_ARCH_AARCH64
#else
#error "Unsupported Linux architecture for cs3 seccomp sandbox"
#endif

#ifndef __NR_pidfd_send_signal
#define __NR_pidfd_send_signal 424
#endif
#ifndef __NR_io_uring_setup
#define __NR_io_uring_setup 425
#endif
#ifndef __NR_io_uring_enter
#define __NR_io_uring_enter 426
#endif
#ifndef __NR_io_uring_register
#define __NR_io_uring_register 427
#endif
#ifndef __NR_open_tree
#define __NR_open_tree 428
#endif
#ifndef __NR_move_mount
#define __NR_move_mount 429
#endif
#ifndef __NR_fsopen
#define __NR_fsopen 430
#endif
#ifndef __NR_fsconfig
#define __NR_fsconfig 431
#endif
#ifndef __NR_fsmount
#define __NR_fsmount 432
#endif
#ifndef __NR_fspick
#define __NR_fspick 433
#endif
#ifndef __NR_pidfd_open
#define __NR_pidfd_open 434
#endif
#ifndef __NR_clone3
#define __NR_clone3 435
#endif
#ifndef __NR_pidfd_getfd
#define __NR_pidfd_getfd 438
#endif

#define MAX_DNS_SERVERS 16

static int g_sandbox_active = 0;
static int g_net_guard_enabled = 0;
static volatile int g_seccomp_installed = 0;
static pthread_once_t g_net_init_once = PTHREAD_ONCE_INIT;

static int (*g_real_connect)(int, const struct sockaddr *, socklen_t) = NULL;
static ssize_t (*g_real_sendto)(int, const void *, size_t, int, const struct sockaddr *, socklen_t) = NULL;
static ssize_t (*g_real_sendmsg)(int, const struct msghdr *, int) = NULL;
static int (*g_real_sendmmsg)(int, struct mmsghdr *, unsigned int, int) = NULL;

static struct in_addr g_dns_v4[MAX_DNS_SERVERS];
static size_t g_dns_v4_count = 0;
static struct in6_addr g_dns_v6[MAX_DNS_SERVERS];
static size_t g_dns_v6_count = 0;
static const char *g_sandbox_home = NULL;
static const char *g_sandbox_tmp = NULL;

static void parse_resolv_conf(void) {
    FILE *fp = fopen("/etc/resolv.conf", "re");
    if (!fp) return;

    char line[512];
    while (fgets(line, sizeof(line), fp)) {
        char *p = line;
        while (*p == ' ' || *p == '\t') p++;
        if (*p == '#' || *p == ';' || *p == '\0' || *p == '\n') continue;
        if (strncmp(p, "nameserver", 10) != 0) continue;
        p += 10;
        if (*p != ' ' && *p != '\t') continue;
        while (*p == ' ' || *p == '\t') p++;

        char *end = p;
        while (*end && *end != ' ' && *end != '\t' && *end != '\r' && *end != '\n' && *end != '%' && *end != '#') {
            end++;
        }
        *end = '\0';
        if (!*p) continue;

        struct in_addr a4;
        struct in6_addr a6;
        if (inet_pton(AF_INET, p, &a4) == 1) {
            if (g_dns_v4_count < MAX_DNS_SERVERS) {
                g_dns_v4[g_dns_v4_count++] = a4;
            }
        } else if (inet_pton(AF_INET6, p, &a6) == 1) {
            if (g_dns_v6_count < MAX_DNS_SERVERS) {
                g_dns_v6[g_dns_v6_count++] = a6;
            }
        }
    }
    fclose(fp);
}

static void init_net_guard_state(void) {
    const char *active = getenv("CS3_SANDBOX_ACTIVE");
    if (active && strcmp(active, "1") == 0) {
        g_sandbox_active = 1;
    }
    const char *net_guard = getenv("CS3_SANDBOX_NET_GUARD");
    if (g_sandbox_active && net_guard && strcmp(net_guard, "1") == 0) {
        g_net_guard_enabled = 1;
    }
    g_sandbox_home = getenv("CS3_SANDBOX_HOME");
    g_sandbox_tmp = getenv("CS3_SANDBOX_TMP");
    g_real_connect = (int (*)(int, const struct sockaddr *, socklen_t))dlsym(RTLD_NEXT, "connect");
    g_real_sendto = (ssize_t (*)(int, const void *, size_t, int, const struct sockaddr *, socklen_t))dlsym(RTLD_NEXT, "sendto");
    g_real_sendmsg = (ssize_t (*)(int, const struct msghdr *, int))dlsym(RTLD_NEXT, "sendmsg");
    g_real_sendmmsg = (int (*)(int, struct mmsghdr *, unsigned int, int))dlsym(RTLD_NEXT, "sendmmsg");
    parse_resolv_conf();
}

static void ensure_net_guard_init(void) {
    pthread_once(&g_net_init_once, init_net_guard_state);
}

static int is_configured_dns_v4(uint32_t s_addr) {
    for (size_t i = 0; i < g_dns_v4_count; i++) {
        if (g_dns_v4[i].s_addr == s_addr) return 1;
    }
    return 0;
}

static int is_configured_dns_v6(const struct in6_addr *addr) {
    for (size_t i = 0; i < g_dns_v6_count; i++) {
        if (memcmp(&g_dns_v6[i], addr, sizeof(struct in6_addr)) == 0) return 1;
    }
    return 0;
}

static int path_starts_with_dir(const char *path, size_t path_len, const char *dir) {
    if (!dir || !*dir || path_len == 0) return 0;
    size_t dlen = strlen(dir);
    if (path_len < dlen) return 0;
    if (strncmp(path, dir, dlen) != 0) return 0;
    if (path_len == dlen) return 1;
    return path[dlen] == '/';
}

static int is_blocked_unix_socket(const struct sockaddr *addr, socklen_t addrlen) {
    size_t path_offset = offsetof(struct sockaddr_un, sun_path);
    if ((size_t)addrlen <= path_offset) {
        return 0; // Unnamed/autobind socket
    }
    const struct sockaddr_un *un = (const struct sockaddr_un *)addr;
    size_t max_len = (size_t)addrlen - path_offset;
    // Abstract namespace Unix sockets bypass filesystem permissions/Landlock completely.
    if (un->sun_path[0] == '\0') {
        return 1;
    }
    size_t path_len = strnlen(un->sun_path, max_len);
    for (size_t i = 0; i + 1 < path_len; i++) {
        if (un->sun_path[i] == '.' && un->sun_path[i + 1] == '.') {
            return 1;
        }
    }
    if (path_starts_with_dir(un->sun_path, path_len, g_sandbox_tmp) ||
        path_starts_with_dir(un->sun_path, path_len, g_sandbox_home)) {
        return 0;
    }
    return 1;
}

static int is_blocked_ipv4(const uint8_t b[4]) {
    uint8_t b0 = b[0];
    uint8_t b1 = b[1];
    if (b0 == 0) return 1;                             // 0.0.0.0/8 (unspecified / this host)
    if (b0 == 10) return 1;                            // 10.0.0.0/8 RFC1918
    if (b0 == 100 && (b1 >= 64 && b1 <= 127)) return 1;// 100.64.0.0/10 CGNAT
    if (b0 == 127) return 1;                           // 127.0.0.0/8 Loopback
    if (b0 == 169 && b1 == 254) return 1;              // 169.254.0.0/16 Link-local / cloud metadata
    if (b0 == 172 && (b1 >= 16 && b1 <= 31)) return 1; // 172.16.0.0/12 RFC1918
    if (b0 == 192 && b1 == 168) return 1;              // 192.168.0.0/16 RFC1918
    if (b0 >= 224) return 1;                           // 224.0.0.0/4 multicast + 240.0.0.0/4 reserved/broadcast
    return 0;
}

static int is_blocked_destination(const struct sockaddr *addr, socklen_t addrlen) {
    if (!addr) return 0;

    if (addr->sa_family == AF_UNIX) {
        return is_blocked_unix_socket(addr, addrlen);
    }

    if (addr->sa_family == AF_INET && addrlen >= (socklen_t)sizeof(struct sockaddr_in)) {
        const struct sockaddr_in *sin = (const struct sockaddr_in *)addr;
        uint16_t port = ntohs(sin->sin_port);
        if (port == 53 && is_configured_dns_v4(sin->sin_addr.s_addr)) {
            return 0;
        }
        const uint8_t *b = (const uint8_t *)&sin->sin_addr.s_addr;
        return is_blocked_ipv4(b);
    }

    if (addr->sa_family == AF_INET6 && addrlen >= (socklen_t)sizeof(struct sockaddr_in6)) {
        const struct sockaddr_in6 *sin6 = (const struct sockaddr_in6 *)addr;
        uint16_t port = ntohs(sin6->sin6_port);
        if (port == 53 && is_configured_dns_v6(&sin6->sin6_addr)) {
            return 0;
        }
        const uint8_t *a = sin6->sin6_addr.s6_addr;

        // IPv4-mapped IPv6 (::ffff:a.b.c.d) is used by dual-stack JVM sockets on Linux.
        static const uint8_t v4mapped_prefix[12] = {0,0,0,0, 0,0,0,0, 0,0,0xff,0xff};
        if (memcmp(a, v4mapped_prefix, 12) == 0) {
            uint32_t v4_addr;
            memcpy(&v4_addr, a + 12, sizeof(v4_addr));
            if (port == 53 && is_configured_dns_v4(v4_addr)) {
                return 0;
            }
            return is_blocked_ipv4(a + 12);
        }

        int all_zero_12 = 1;
        for (int i = 0; i < 12; i++) {
            if (a[i] != 0) {
                all_zero_12 = 0;
                break;
            }
        }
        if (all_zero_12) return 1;                               // ::, ::1, and IPv4-compatible ::a.b.c.d
        if (a[0] == 0x00 && a[1] == 0x64 && a[2] == 0xff && a[3] == 0x9b) return 1; // 64:ff9b::/96 NAT64
        if (a[0] == 0x20 && a[1] == 0x02) return 1;              // 2002::/16 6to4
        if ((a[0] & 0xfe) == 0xfc) return 1;                     // fc00::/7 ULA
        if (a[0] == 0xfe && (a[1] & 0xc0) == 0x80) return 1;     // fe80::/10 Link-local
        if (a[0] == 0xff) return 1;                              // ff00::/8 Multicast
    }

    return 0;
}

int connect(int sockfd, const struct sockaddr *addr, socklen_t addrlen) {
    ensure_net_guard_init();
    if (!g_real_connect) {
        errno = ENOSYS;
        return -1;
    }
    if (g_net_guard_enabled && is_blocked_destination(addr, addrlen)) {
        errno = EACCES;
        return -1;
    }
    return g_real_connect(sockfd, addr, addrlen);
}

ssize_t sendto(int sockfd, const void *buf, size_t len, int flags,
               const struct sockaddr *dest_addr, socklen_t addrlen) {
    ensure_net_guard_init();
    if (!g_real_sendto) {
        errno = ENOSYS;
        return -1;
    }
    if (g_net_guard_enabled && dest_addr && addrlen > 0 &&
        is_blocked_destination(dest_addr, addrlen)) {
        errno = EACCES;
        return -1;
    }
    return g_real_sendto(sockfd, buf, len, flags, dest_addr, addrlen);
}

ssize_t sendmsg(int sockfd, const struct msghdr *msg, int flags) {
    ensure_net_guard_init();
    if (!g_real_sendmsg) {
        errno = ENOSYS;
        return -1;
    }
    if (g_net_guard_enabled && msg && msg->msg_name && msg->msg_namelen > 0 &&
        is_blocked_destination((const struct sockaddr *)msg->msg_name, (socklen_t)msg->msg_namelen)) {
        errno = EACCES;
        return -1;
    }
    return g_real_sendmsg(sockfd, msg, flags);
}

int sendmmsg(int sockfd, struct mmsghdr *msgvec, unsigned int vlen, int flags) {
    ensure_net_guard_init();
    if (!g_real_sendmmsg) {
        errno = ENOSYS;
        return -1;
    }
    if (g_net_guard_enabled && msgvec) {
        for (unsigned int i = 0; i < vlen; i++) {
            const struct msghdr *msg = &msgvec[i].msg_hdr;
            if (msg->msg_name && msg->msg_namelen > 0 &&
                is_blocked_destination((const struct sockaddr *)msg->msg_name, (socklen_t)msg->msg_namelen)) {
                errno = EACCES;
                return -1;
            }
        }
    }
    return g_real_sendmmsg(sockfd, msgvec, vlen, flags);
}

#define DENY_SYSCALL_ERRNO(nr_val, err_val) \
    BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)(nr_val), 0, 1), \
    BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ERRNO | ((err_val) & 0x0000ffff))

#define DENY_SYSCALL(nr_val) DENY_SYSCALL_ERRNO((nr_val), EPERM)

static int install_seccomp_filter(void) {
    if (__sync_val_compare_and_swap(&g_seccomp_installed, 0, 1) != 0) {
        return 0;
    }

    struct sock_filter filter[] = {
        // Reject foreign syscall ABIs (e.g. 32-bit int 0x80 compat on x86_64).
        BPF_STMT(BPF_LD | BPF_W | BPF_ABS, (uint32_t)offsetof(struct seccomp_data, arch)),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, EXPECTED_AUDIT_ARCH, 1, 0),
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ERRNO | (EPERM & 0x0000ffff)),

        // Load syscall number once and check disallowed process/escape/io_uring/server calls.
        BPF_STMT(BPF_LD | BPF_W | BPF_ABS, (uint32_t)offsetof(struct seccomp_data, nr)),
        DENY_SYSCALL(__NR_execve),
        DENY_SYSCALL(__NR_execveat),
#ifdef __NR_fork
        DENY_SYSCALL(__NR_fork),
#endif
#ifdef __NR_vfork
        DENY_SYSCALL(__NR_vfork),
#endif
        // glibc 2.34+ only falls back from clone3() to clone(CLONE_THREAD) on ENOSYS, not EPERM.
        DENY_SYSCALL_ERRNO(__NR_clone3, ENOSYS),
        DENY_SYSCALL(__NR_ptrace),
        DENY_SYSCALL(__NR_process_vm_readv),
        DENY_SYSCALL(__NR_process_vm_writev),
        DENY_SYSCALL(__NR_mount),
        DENY_SYSCALL(__NR_umount2),
        DENY_SYSCALL(__NR_pivot_root),
        DENY_SYSCALL(__NR_chroot),
        DENY_SYSCALL(__NR_setns),
        DENY_SYSCALL(__NR_unshare),
        DENY_SYSCALL(__NR_io_uring_setup),
        DENY_SYSCALL(__NR_io_uring_enter),
        DENY_SYSCALL(__NR_io_uring_register),
        DENY_SYSCALL(__NR_open_tree),
        DENY_SYSCALL(__NR_move_mount),
        DENY_SYSCALL(__NR_fsopen),
        DENY_SYSCALL(__NR_fsconfig),
        DENY_SYSCALL(__NR_fsmount),
        DENY_SYSCALL(__NR_fspick),
        DENY_SYSCALL(__NR_pidfd_open),
        DENY_SYSCALL(__NR_pidfd_getfd),
        DENY_SYSCALL(__NR_pidfd_send_signal),
        DENY_SYSCALL(__NR_kill),
        DENY_SYSCALL(__NR_listen),
#ifdef __NR_bpf
        DENY_SYSCALL(__NR_bpf),
#endif
#ifdef __NR_perf_event_open
        DENY_SYSCALL(__NR_perf_event_open),
#endif
#ifdef __NR_userfaultfd
        DENY_SYSCALL(__NR_userfaultfd),
#endif
#ifdef __NR_open_by_handle_at
        DENY_SYSCALL(__NR_open_by_handle_at),
#endif
#ifdef __NR_name_to_handle_at
        DENY_SYSCALL(__NR_name_to_handle_at),
#endif
#ifdef __NR_kexec_load
        DENY_SYSCALL(__NR_kexec_load),
#endif
#ifdef __NR_kexec_file_load
        DENY_SYSCALL(__NR_kexec_file_load),
#endif
#ifdef __NR_init_module
        DENY_SYSCALL(__NR_init_module),
#endif
#ifdef __NR_finit_module
        DENY_SYSCALL(__NR_finit_module),
#endif
#ifdef __NR_delete_module
        DENY_SYSCALL(__NR_delete_module),
#endif
#ifdef __NR_keyctl
        DENY_SYSCALL(__NR_keyctl),
#endif
#ifdef __NR_add_key
        DENY_SYSCALL(__NR_add_key),
#endif
#ifdef __NR_request_key
        DENY_SYSCALL(__NR_request_key),
#endif
#ifdef __NR_personality
        DENY_SYSCALL(__NR_personality),
#endif
#ifdef __NR_reboot
        DENY_SYSCALL(__NR_reboot),
#endif
#ifdef __NR_swapon
        DENY_SYSCALL(__NR_swapon),
#endif
#ifdef __NR_swapoff
        DENY_SYSCALL(__NR_swapoff),
#endif
#ifdef __NR_quotactl
        DENY_SYSCALL(__NR_quotactl),
#endif

        // Allow clone() only when CLONE_THREAD is set (JVM threads), blocking process forks.
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)__NR_clone, 0, 5),
        BPF_STMT(BPF_LD | BPF_W | BPF_ABS, (uint32_t)offsetof(struct seccomp_data, args[0])),
        BPF_STMT(BPF_ALU | BPF_AND | BPF_K, (uint32_t)CLONE_THREAD),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, 0, 0, 1),
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ERRNO | (EPERM & 0x0000ffff)),
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW),

        // Restrict socket(domain, ...) to IPv4, IPv6, and Unix domain (guarded via preload hooks).
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)__NR_socket, 0, 6),
        BPF_STMT(BPF_LD | BPF_W | BPF_ABS, (uint32_t)offsetof(struct seccomp_data, args[0])),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)AF_INET, 3, 0),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)AF_INET6, 2, 0),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)AF_UNIX, 1, 0),
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ERRNO | (EPERM & 0x0000ffff)),
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW),

        // Prevent worker from clearing PR_SET_PDEATHSIG or re-enabling PR_SET_DUMPABLE.
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)__NR_prctl, 0, 4),
        BPF_STMT(BPF_LD | BPF_W | BPF_ABS, (uint32_t)offsetof(struct seccomp_data, args[0])),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)PR_SET_PDEATHSIG, 1, 0),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)PR_SET_DUMPABLE, 0, 1),
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ERRNO | (EPERM & 0x0000ffff)),

        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW),
    };

    struct sock_fprog prog = {
        .len = (unsigned short)(sizeof(filter) / sizeof(filter[0])),
        .filter = filter,
    };

    if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) != 0) {
        fprintf(stderr, "cs3-sandbox-preload: PR_SET_NO_NEW_PRIVS failed (errno=%d)\n", errno);
        __sync_lock_release(&g_seccomp_installed);
        return -1;
    }

    if (syscall(SYS_seccomp, SECCOMP_SET_MODE_FILTER, SECCOMP_FILTER_FLAG_TSYNC, &prog) != 0) {
        fprintf(stderr, "cs3-sandbox-preload: seccomp TSYNC filter failed (errno=%d)\n", errno);
        __sync_lock_release(&g_seccomp_installed);
        return -1;
    }
    return 0;
}

static jboolean activate_seccomp_from_jni(void) {
    ensure_net_guard_init();
    if (!g_sandbox_active) {
        return JNI_FALSE;
    }
    return install_seccomp_filter() == 0 ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_lagradost_cloudstream3_desktop_sandbox_worker_LinuxSandboxGuard_installSeccompFilter(JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    return activate_seccomp_from_jni();
}

JNIEXPORT jboolean JNICALL
Java_com_lagradost_mihon_worker_LinuxSandboxGuard_installSeccompFilter(JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    return activate_seccomp_from_jni();
}

__attribute__((constructor)) static void cs3_sandbox_preload_init(void) {
    ensure_net_guard_init();
}
