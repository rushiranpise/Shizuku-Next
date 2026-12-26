#include "android.h"

extern "C" int shizuku_starter_main(int argc, char **argv);
extern "C" int shizuku_android_api_level() {
    return android::GetApiLevel();
}

int main(int argc, char **argv) {
    return shizuku_starter_main(argc, argv);
}
