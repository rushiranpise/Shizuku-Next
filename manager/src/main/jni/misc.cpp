#include <sys/types.h>
#include <cstdint>
#include <cstddef>
#include "misc.h"

extern "C" {
ssize_t shizuku_fdgets(char *, size_t, int);
int shizuku_get_proc_name(int, char *, size_t);
int shizuku_is_shizuku_server(int, const char *);
int shizuku_is_num(const char *);
int shizuku_copyfile(const char *, const char *);
uintptr_t shizuku_memsearch(uintptr_t, uintptr_t, const void *, size_t);
int shizuku_switch_mnt_ns(int);
void shizuku_foreach_proc(void (*)(int));
char *shizuku_trim(char *);
}

ssize_t fdgets(char *buf, size_t size, int fd) { return shizuku_fdgets(buf, size, fd); }
int get_proc_name(int pid, char *name, size_t size) { return shizuku_get_proc_name(pid, name, size); }
int is_shizuku_server(int pid, const char *target) { return shizuku_is_shizuku_server(pid, target); }
int is_num(const char *s) { return shizuku_is_num(s); }
int copyfile(const char *src, const char *dst) { return shizuku_copyfile(src, dst); }
uintptr_t memsearch(uintptr_t start, uintptr_t end, const void *value, size_t size) {
    return shizuku_memsearch(start, end, value, size);
}
int switch_mnt_ns(int pid) { return shizuku_switch_mnt_ns(pid); }
void foreach_proc(foreach_proc_function *func) {
    shizuku_foreach_proc(reinterpret_cast<void (*)(int)>(func));
}
char *trim(char *str) { return shizuku_trim(str); }
