#include "cgroup.h"

extern "C" unsigned char shizuku_switch_cgroup(const char *path, int pid);

namespace cgroup {
    bool switch_cgroup(const char *path, int pid) {
        return shizuku_switch_cgroup(path, pid) != 0;
    }
}
