#define _GNU_SOURCE
#include <arpa/inet.h>
#include <dlfcn.h>
#include <errno.h>
#include <jni.h>
#include <linux/audit.h>
#include <linux/filter.h>
#include <linux/seccomp.h>
#include <netinet/in.h>
#include <sched.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/prctl.h>
#include <sys/socket.h>
#include <sys/syscall.h>
#include <unistd.h>

#if defined(__x86_64__)
#define EXPECTED_AUDIT_ARCH AUDIT_ARCH_X86_64
#elif defined(__aarch64__)
#define EXPECTED_AUDIT_ARCH AUDIT_ARCH_AARCH64
#else
#error "Unsupported Linux architecture for cs3 seccomp sandbox"
#endif

#ifndef __NR_clone3
#define __NR_clone3 435
#endif

static int g_sandbox_active = 0;
static int g_net_guard_enabled = 0;
static volatile int g_seccomp_installed = 0;
static int (*g_real_connect)(int, const struct sockaddr *, socklen_t) = NULL;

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
    return 0;
}

static int is_blocked_destination(const struct sockaddr *addr, socklen_t addrlen) {
    if (!addr) return 0;

    if (addr->sa_family == AF_INET && addrlen >= (socklen_t)sizeof(struct sockaddr_in)) {
        const struct sockaddr_in *sin = (const struct sockaddr_in *)addr;
        uint16_t port = ntohs(sin->sin_port);
        if (port == 53) return 0; // Allow local/stub systemd-resolved DNS lookups.
        const uint8_t *b = (const uint8_t *)&sin->sin_addr.s_addr;
        return is_blocked_ipv4(b);
    }

    if (addr->sa_family == AF_INET6 && addrlen >= (socklen_t)sizeof(struct sockaddr_in6)) {
        const struct sockaddr_in6 *sin6 = (const struct sockaddr_in6 *)addr;
        uint16_t port = ntohs(sin6->sin6_port);
        if (port == 53) return 0;
        const uint8_t *a = sin6->sin6_addr.s6_addr;

        // IPv4-mapped IPv6 (::ffff:a.b.c.d) is used by dual-stack JVM sockets on Linux.
        static const uint8_t v4mapped_prefix[12] = {0,0,0,0, 0,0,0,0, 0,0,0xff,0xff};
        if (memcmp(a, v4mapped_prefix, 12) == 0) {
            return is_blocked_ipv4(a + 12);
        }

        int all_zero_15 = 1;
        for (int i = 0; i < 15; i++) {
            if (a[i] != 0) {
                all_zero_15 = 0;
                break;
            }
        }
        if (all_zero_15 && (a[15] == 0 || a[15] == 1)) return 1; // :: and ::1
        if ((a[0] & 0xfe) == 0xfc) return 1;                     // fc00::/7 ULA
        if (a[0] == 0xfe && (a[1] & 0xc0) == 0x80) return 1;     // fe80::/10 Link-local
    }

    return 0;
}

int connect(int sockfd, const struct sockaddr *addr, socklen_t addrlen) {
    if (!g_real_connect) {
        g_real_connect = (int (*)(int, const struct sockaddr *, socklen_t))dlsym(RTLD_NEXT, "connect");
        if (!g_real_connect) {
            errno = ENOSYS;
            return -1;
        }
    }
    if (g_net_guard_enabled && is_blocked_destination(addr, addrlen)) {
        errno = EACCES;
        return -1;
    }
    return g_real_connect(sockfd, addr, addrlen);
}

#define DENY_SYSCALL(nr_val) \
    BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)(nr_val), 0, 1), \
    BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ERRNO | (EPERM & 0x0000ffff))

static int install_seccomp_filter(void) {
    if (__sync_val_compare_and_swap(&g_seccomp_installed, 0, 1) != 0) {
        return 0;
    }

    struct sock_filter filter[] = {
        // Reject foreign syscall ABIs (e.g. 32-bit int 0x80 compat on x86_64).
        BPF_STMT(BPF_LD | BPF_W | BPF_ABS, (uint32_t)offsetof(struct seccomp_data, arch)),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, EXPECTED_AUDIT_ARCH, 1, 0),
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ERRNO | (EPERM & 0x0000ffff)),

        // Load syscall number once and check disallowed process/escape calls.
        BPF_STMT(BPF_LD | BPF_W | BPF_ABS, (uint32_t)offsetof(struct seccomp_data, nr)),
        DENY_SYSCALL(__NR_execve),
        DENY_SYSCALL(__NR_execveat),
#ifdef __NR_fork
        DENY_SYSCALL(__NR_fork),
#endif
#ifdef __NR_vfork
        DENY_SYSCALL(__NR_vfork),
#endif
        DENY_SYSCALL(__NR_clone3),
        DENY_SYSCALL(__NR_ptrace),
        DENY_SYSCALL(__NR_process_vm_readv),
        DENY_SYSCALL(__NR_process_vm_writev),
        DENY_SYSCALL(__NR_mount),
        DENY_SYSCALL(__NR_umount2),
        DENY_SYSCALL(__NR_pivot_root),
        DENY_SYSCALL(__NR_chroot),
        DENY_SYSCALL(__NR_setns),
        DENY_SYSCALL(__NR_unshare),

        // Allow clone() only when CLONE_THREAD is set (JVM threads), blocking process forks.
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, (uint32_t)__NR_clone, 0, 4),
        BPF_STMT(BPF_LD | BPF_W | BPF_ABS, (uint32_t)offsetof(struct seccomp_data, args[0])),
        BPF_STMT(BPF_ALU | BPF_AND | BPF_K, (uint32_t)CLONE_THREAD),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, 0, 0, 1),
        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ERRNO | (EPERM & 0x0000ffff)),

        BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW),
    };

    struct sock_fprog prog = {
        .len = (unsigned short)(sizeof(filter) / sizeof(filter[0])),
        .filter = filter,
    };

    if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) != 0) {
        fprintf(stderr, "cs3-sandbox-preload: PR_SET_NO_NEW_PRIVS failed (errno=%d)\n", errno);
        return -1;
    }

    if (syscall(SYS_seccomp, SECCOMP_SET_MODE_FILTER, SECCOMP_FILTER_FLAG_TSYNC, &prog) != 0) {
        fprintf(stderr, "cs3-sandbox-preload: seccomp TSYNC filter failed (errno=%d)\n", errno);
        return -1;
    }
    return 0;
}

static jboolean activate_seccomp_from_jni(void) {
    if (!g_sandbox_active) {
        const char *active = getenv("CS3_SANDBOX_ACTIVE");
        if (!active || strcmp(active, "1") != 0) {
            return JNI_FALSE;
        }
        g_sandbox_active = 1;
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
    const char *active = getenv("CS3_SANDBOX_ACTIVE");
    if (!active || strcmp(active, "1") != 0) {
        return;
    }
    g_sandbox_active = 1;
    g_real_connect = (int (*)(int, const struct sockaddr *, socklen_t))dlsym(RTLD_NEXT, "connect");
    const char *net_guard = getenv("CS3_SANDBOX_NET_GUARD");
    if (net_guard && strcmp(net_guard, "1") == 0) {
        g_net_guard_enabled = 1;
    }
}
