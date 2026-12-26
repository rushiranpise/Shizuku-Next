#ifndef MISC_H
#define MISC_H

#include <sys/types.h>
#include <stddef.h>
#include <stdint.h>

ssize_t fdgets(char *buf, size_t size, int fd);
int is_num(const char *s);
int copyfile(const char *src_path, const char *dst_path);
uintptr_t memsearch(const uintptr_t start, const uintptr_t end, const void *value, size_t size);
int switch_mnt_ns(int pid);
int get_proc_name(int pid, char *name, size_t _size);
int is_shizuku_server(int pid, const char *target_name);

using foreach_proc_function = void(pid_t);
void foreach_proc(foreach_proc_function *func);

char *trim(char *str);

#endif // MISC_H
