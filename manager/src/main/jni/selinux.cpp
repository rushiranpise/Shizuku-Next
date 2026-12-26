#include "selinux.h"

extern "C" {
void shizuku_selinux_init();
int shizuku_selinux_getcon(char **);
int shizuku_selinux_setcon(const char *);
int shizuku_selinux_setfilecon(const char *, const char *);
int shizuku_selinux_check_access(const char *, const char *, const char *, const char *, void *);
void shizuku_selinux_freecon(char *);
}

namespace se {
    static int rust_getcon(char **context) { return shizuku_selinux_getcon(context); }
    static int rust_setcon(const char *context) { return shizuku_selinux_setcon(context); }
    static int rust_setfilecon(const char *path, const char *context) {
        return shizuku_selinux_setfilecon(path, context);
    }
    static int rust_check_access(const char *s, const char *t, const char *c,
                                 const char *p, void *audit) {
        return shizuku_selinux_check_access(s, t, c, p, audit);
    }
    static void rust_freecon(char *context) { shizuku_selinux_freecon(context); }

    getcon_t *getcon = rust_getcon;
    setcon_t *setcon = rust_setcon;
    setfilecon_t *setfilecon = rust_setfilecon;
    selinux_check_access_t *selinux_check_access = rust_check_access;
    freecon_t *freecon = rust_freecon;

    void init() { shizuku_selinux_init(); }
}
