use std::ffi::{c_char, c_int, c_void, CStr, CString};
use std::fs::{self, File, OpenOptions};
use std::io::{self, Write};
use std::path::{Path, PathBuf};
use std::ptr;
use std::sync::atomic::{AtomicI32, Ordering};
use std::sync::Mutex;

unsafe extern "C" {
    fn getuid() -> u32;
    fn getpid() -> c_int;
    fn fork() -> c_int;
    fn pipe(fds: *mut c_int) -> c_int;
    fn close(fd: c_int) -> c_int;
    fn read(fd: c_int, buf: *mut c_void, count: usize) -> isize;
    fn write(fd: c_int, buf: *const c_void, count: usize) -> isize;
    fn setsid() -> c_int;
    fn chdir(path: *const c_char) -> c_int;
    fn open(path: *const c_char, flags: c_int, ...) -> c_int;
    fn dup2(oldfd: c_int, newfd: c_int) -> c_int;
    fn execvp(file: *const c_char, argv: *const *const c_char) -> c_int;
    fn setenv(name: *const c_char, value: *const c_char, overwrite: c_int) -> c_int;
    fn unsetenv(name: *const c_char) -> c_int;
    fn usleep(usec: u32) -> c_int;
    fn waitpid(pid: c_int, status: *mut c_int, options: c_int) -> c_int;
    fn kill(pid: c_int, sig: c_int) -> c_int;
    fn access(path: *const c_char, mode: c_int) -> c_int;
    fn __system_property_get(name: *const c_char, value: *mut c_char) -> c_int;
    fn __android_log_write(priority: c_int, tag: *const c_char, text: *const c_char) -> c_int;
    fn _exit(status: c_int) -> !;
    fn shizuku_selinux_init();
    fn shizuku_selinux_getcon(out: *mut *mut c_char) -> c_int;
    fn shizuku_selinux_check_access(
        s: *const c_char,
        t: *const c_char,
        class: *const c_char,
        perm: *const c_char,
        audit: *mut c_void,
    ) -> c_int;
    fn shizuku_selinux_freecon(context: *mut c_char);
    fn shizuku_switch_cgroup(path: *const c_char, pid: c_int) -> u8;
    fn shizuku_switch_mnt_ns(pid: c_int) -> c_int;
    fn shizuku_is_shizuku_server(pid: c_int, target: *const c_char) -> c_int;
    fn shizuku_foreach_proc(callback: unsafe extern "C" fn(c_int));
}

const EXIT_FATAL_SET_CLASSPATH: i32 = 3;
const EXIT_READLINK: i32 = 1;
const EXIT_FATAL_FORK: i32 = 4;
const EXIT_FATAL_APP_PROCESS: i32 = 5;
const EXIT_FATAL_UID: i32 = 6;
const EXIT_FATAL_PM_PATH: i32 = 7;
const EXIT_FATAL_BINDER_BLOCKED_BY_SELINUX: i32 = 10;
const SERVER_NAME: &str = "shizuku_server";
const SERVER_CLASS: &str = "rikka.shizuku.server.ShizukuService";
const SERVER_ATTEMPTS: usize = 16;
const SERVER_ATTEMPT_INTERVAL_US: u32 = 16_000;
const SERVER_WATCH_ATTEMPTS: usize = 15;
const SERVER_WATCH_INTERVAL_US: u32 = 200_000;
const MANAGER_LOG_MAX_SIZE: u64 = 256 * 1024;
const WNOHANG: c_int = 1;
const O_RDWR: c_int = 2;
const R_OK: c_int = 4;
const SIGKILL: c_int = 9;
const LOG_TAG: &[u8] = b"ShizukuServiceStarter\0";
static MANAGER_LOG: Mutex<Option<File>> = Mutex::new(None);
static KILLED_COUNT: AtomicI32 = AtomicI32::new(0);

fn android_api_level() -> c_int {
    let name = b"ro.build.version.sdk\0";
    let mut value = [0 as c_char; 96];
    if unsafe { __system_property_get(name.as_ptr().cast(), value.as_mut_ptr()) } <= 0 {
        return 0;
    }
    unsafe {
        CStr::from_ptr(value.as_ptr())
            .to_string_lossy()
            .parse::<c_int>()
            .unwrap_or(0)
    }
}

fn android_log(priority: c_int, message: &str) {
    let Ok(message) = CString::new(message.replace('\0', "\\0")) else {
        return;
    };
    unsafe {
        __android_log_write(priority, LOG_TAG.as_ptr().cast(), message.as_ptr());
    }
}
fn log_manager(message: &str) {
    if let Ok(mut guard) = MANAGER_LOG.lock() {
        if let Some(file) = guard.as_mut() {
            let _ = file.write_all(message.as_bytes());
            let _ = file.flush();
        }
    }
}
fn info(message: &str) {
    print!("{message}");
    let _ = io::stdout().flush();
    android_log(4, message);
    log_manager(message);
}
fn error(message: &str) {
    eprint!("{message}");
    let _ = io::stderr().flush();
    android_log(6, message);
    log_manager(message);
}
fn debug(message: &str) {
    android_log(3, message);
}

fn package_from_path(path: &str) -> Option<String> {
    let marker = "/data/app/";
    let app = path.find(marker)?;
    let mut start = app + marker.len();
    if path[start..].starts_with("~~") {
        start = start + path[start..].find('/')? + 1;
    }
    let rest = &path[start..];
    let dir = rest.split('/').next()?;
    let package = dir.split('-').next()?;
    if package.is_empty() {
        None
    } else {
        Some(package.to_owned())
    }
}

fn open_manager_log(manager_path: &str) {
    let Some(package) = package_from_path(manager_path) else {
        return;
    };
    let base = PathBuf::from(format!("/storage/emulated/0/Android/data/{package}"));
    let files_dir = base.join("files");
    let media_dir = PathBuf::from(format!("/storage/emulated/0/Android/media/{package}"));
    let _ = fs::create_dir_all(&files_dir);
    let _ = fs::create_dir_all(&media_dir);
    for path in [files_dir.join("starter.log"), media_dir.join("starter.log")] {
        if let Ok(meta) = fs::metadata(&path) {
            if meta.len() > MANAGER_LOG_MAX_SIZE {
                let _ = File::create(&path);
            }
        }
        if let Ok(file) = OpenOptions::new().create(true).append(true).open(&path) {
            if let Ok(mut guard) = MANAGER_LOG.lock() {
                *guard = Some(file);
            }
            info("info: ---- start ----\n");
            info(&format!("info: starter log is {}\n", path.display()));
            return;
        }
    }
    error(&format!(
        "warn: no writable place for the starter's log in {}\n",
        files_dir.display()
    ));
}

fn check_selinux(source: &CStr, target: &CStr, class: &CStr, permission: &CStr) -> c_int {
    let result = unsafe {
        shizuku_selinux_check_access(
            source.as_ptr(),
            target.as_ptr(),
            class.as_ptr(),
            permission.as_ptr(),
            ptr::null_mut(),
        )
    };
    if cfg!(feature = "debug-starter") || result != 0 {
        let message = format!(
            "info: selinux_check_access {} {} {} {}: {}\n",
            source.to_string_lossy(),
            target.to_string_lossy(),
            class.to_string_lossy(),
            permission.to_string_lossy(),
            result
        );
        print!("{message}");
        let _ = io::stdout().flush();
    }
    result
}

fn log_cgroup(when: &str) {
    match fs::read_to_string("/proc/self/cgroup") {
        Ok(contents) => {
            for line in contents.lines() {
                info(&format!("info: cgroup {when}: {line}\n"));
            }
        }
        Err(e) => error(&format!(
            "info: cgroup {when}: can't read /proc/self/cgroup ({})\n",
            e
        )),
    }
}
fn move_into_cgroup(path: &str, pid: i32) -> i32 {
    let Ok(path_c) = CString::new(path) else {
        return 0;
    };
    if unsafe { shizuku_switch_cgroup(path_c.as_ptr(), pid) } == 0 {
        info(&format!(
            "info: switch cgroup, could not move this process into {path}\n"
        ));
        0
    } else {
        info(&format!(
            "info: switch cgroup, moved this process into {path}\n"
        ));
        1
    }
}
fn switch_cgroup(system_uid: bool) {
    let pid = unsafe { getpid() };
    let mut moved = 0;
    for path in ["/acct", "/sys/fs/cgroup", "/dev/cg2_bpf"] {
        moved += move_into_cgroup(path, pid);
    }
    if system_uid {
        for path in ["/acct/uid_0", "/sys/fs/cgroup/uid_0"] {
            moved += move_into_cgroup(path, pid);
        }
    }
    let property = CString::new("ro.config.per_app_memcg").unwrap();
    let mut value = [0 as c_char; 96];
    if unsafe { __system_property_get(property.as_ptr(), value.as_mut_ptr()) } > 0 {
        let v = unsafe { CStr::from_ptr(value.as_ptr()) }.to_string_lossy();
        if !v.starts_with("false") {
            moved += move_into_cgroup("/dev/memcg/apps", pid);
            if system_uid {
                moved += move_into_cgroup("/dev/memcg/apps/uid_0", pid);
            }
        }
    }
    if moved == 0 {
        error("warn: can't switch cgroup: every path refused\n");
    } else {
        info(&format!(
            "info: switch cgroup, moved this process in {moved} hierarchies\n"
        ));
    }
}

unsafe extern "C" fn visit_process(pid: c_int) {
    if pid == getpid() {
        return;
    }
    let target = b"shizuku_server\0";
    if shizuku_is_shizuku_server(pid, target.as_ptr().cast()) == 0 {
        return;
    }
    info(&format!("info: found active server process {pid}\n"));
    if kill(pid, SIGKILL) == 0 {
        info(&format!("info: killed process {pid}\n"));
        KILLED_COUNT.fetch_add(1, Ordering::Relaxed);
    } else {
        let e = io::Error::last_os_error();
        if e.raw_os_error() == Some(1) {
            error(&format!(
                "warn: can't kill {pid} (owned by another uid), starting anyway\n"
            ));
        } else {
            error(&format!("warn: failed to kill {pid}\n"));
        }
    }
}

fn run_server(dex_path: &str, main_class: &str, process_name: &str) -> Result<(), i32> {
    let dex = CString::new(dex_path).map_err(|_| EXIT_FATAL_PM_PATH)?;
    let classpath = CString::new("CLASSPATH").unwrap();
    if unsafe { setenv(classpath.as_ptr(), dex.as_ptr(), 1) } != 0 {
        error("can't set CLASSPATH\n");
        return Err(EXIT_FATAL_SET_CLASSPATH);
    }
    let _ = unsafe { unsetenv(CString::new("LD_PRELOAD").unwrap().as_ptr()) };
    let parent = Path::new(dex_path).parent().unwrap_or(Path::new("/"));
    let abi = if cfg!(target_arch = "aarch64") {
        "arm64"
    } else if cfg!(target_arch = "arm") {
        "arm"
    } else if cfg!(target_arch = "x86") {
        "x86"
    } else if cfg!(target_arch = "x86_64") {
        "x86_64"
    } else {
        "unknown"
    };
    let lib_path = parent.join("lib").join(abi);
    let mut args = vec![
        "/system/bin/app_process".to_owned(),
        format!("-Djava.class.path={dex_path}"),
        format!("-Dshizuku.library.path={}", lib_path.display()),
        "-Xcompiler-option".into(),
        "--debuggable".into(),
        "-Xcompiler-option".into(),
        "--compiler-filter=speed".into(),
    ];
    if android_api_level() >= 28 {
        args.push("-XjdwpProvider:none".into());
    }
    args.push("/system/bin".into());
    args.push(format!("--nice-name={process_name}"));
    args.push(main_class.into());
    if cfg!(feature = "debug-starter") {
        args.push("--debug".into());
    }
    let strings: Vec<CString> = args
        .iter()
        .map(|s| CString::new(s.as_str()).unwrap())
        .collect();
    let mut argv: Vec<*const c_char> = strings.iter().map(|s| s.as_ptr()).collect();
    argv.push(ptr::null());
    debug("exec app_process");
    unsafe {
        execvp(strings[0].as_ptr(), argv.as_ptr());
    }
    let e = io::Error::last_os_error();
    error(&format!(
        "warn: can't exec /system/bin/app_process ({}: {})\n",
        e.raw_os_error().unwrap_or(0),
        e
    ));
    Ok(())
}

fn start_server(path: &str) -> i32 {
    let mut fds = [0; 2];
    if unsafe { pipe(fds.as_mut_ptr()) } < 0 {
        error("fatal: can't create pipe\n");
        return EXIT_FATAL_FORK;
    }
    let pid = unsafe { fork() };
    if pid < 0 {
        error("fatal: can't fork\n");
        unsafe {
            close(fds[0]);
            close(fds[1]);
        }
        return EXIT_FATAL_FORK;
    }
    if pid == 0 {
        unsafe {
            close(fds[0]);
            setsid();
            chdir(b"/\0".as_ptr().cast());
            let nullfd = open(b"/dev/null\0".as_ptr().cast(), O_RDWR);
            if nullfd >= 0 {
                dup2(nullfd, 0);
                dup2(nullfd, 1);
                dup2(nullfd, 2);
                if nullfd > 2 {
                    close(nullfd);
                }
            }
            let ready = 1u8;
            write(fds[1], (&ready as *const u8).cast(), 1);
            close(fds[1]);
        }
        for _ in 0..SERVER_ATTEMPTS {
            match run_server(path, SERVER_CLASS, SERVER_NAME) {
                Err(code) => unsafe {
                    libc_exit(code);
                },
                Ok(()) => unsafe {
                    usleep(SERVER_ATTEMPT_INTERVAL_US);
                },
            }
        }
        error(&format!(
            "fatal: can't start the server after {SERVER_ATTEMPTS} attempts\n"
        ));
        unsafe {
            libc_exit(EXIT_FATAL_APP_PROCESS);
        }
    }
    unsafe {
        close(fds[1]);
        let mut ready = 0u8;
        let _ = read(fds[0], (&mut ready as *mut u8).cast(), 1);
        close(fds[0]);
    }
    info(&format!("info: shizuku_server pid is {pid}\n"));
    let mut status = 0;
    let mut ended = 0;
    let mut watched = 0;
    for _ in 0..SERVER_WATCH_ATTEMPTS {
        ended = unsafe { waitpid(pid, &mut status, WNOHANG) };
        if ended == pid {
            break;
        }
        watched += 1;
        unsafe {
            usleep(SERVER_WATCH_INTERVAL_US);
        }
    }
    let waited = watched as u32 * (SERVER_WATCH_INTERVAL_US / 1000);
    if ended == pid {
        if status & 0x7f != 0 {
            error(&format!(
                "warn: the server was killed by signal {} after {waited} ms\n",
                status & 0x7f
            ));
        } else {
            error(&format!(
                "warn: the server exited with {} after {waited} ms\n",
                (status >> 8) & 0xff
            ));
        }
    } else {
        info(&format!(
            "info: the server is still running {waited} ms after it was started\n"
        ));
    }
    info("info: shizuku_starter exit with 0\n");
    0
}
unsafe fn libc_exit(code: i32) -> ! {
    _exit(code)
}

#[no_mangle]
/// Runs the native starter process using the supplied command-line arguments.
///
/// # Safety
/// `argv` must reference `argc` valid pointers to NUL-terminated C strings.
pub unsafe extern "C" fn shizuku_starter_main(argc: c_int, argv: *const *const c_char) -> c_int {
    let mut apk_path = String::new();
    for i in 0..argc.max(0) as usize {
        let arg = *argv.add(i);
        if arg.is_null() {
            continue;
        }
        let arg = CStr::from_ptr(arg).to_string_lossy();
        if let Some(path) = arg.strip_prefix("--apk=") {
            apk_path = path.to_owned();
        }
    }
    if let Ok(exe) = fs::read_link("/proc/self/exe") {
        open_manager_log(&exe.to_string_lossy());
    }
    let uid = getuid();
    if uid != 0 && uid != 1000 && uid != 2000 {
        error(&format!(
            "fatal: run Shizuku from non root/system/adb user (uid={uid}).\n"
        ));
        return EXIT_FATAL_UID;
    }
    shizuku_selinux_init();
    if uid == 0 || uid == 1000 {
        log_cgroup("before switch");
        switch_cgroup(uid == 1000);
        log_cgroup("after switch");
        if android_api_level() >= 29 {
            info("info: switching mount namespace to init...\n");
            let _ = shizuku_switch_mnt_ns(1);
        }
    }
    if uid == 0 {
        let mut context: *mut c_char = ptr::null_mut();
        if shizuku_selinux_getcon(&mut context) == 0 && !context.is_null() {
            let source = CString::new("u:r:untrusted_app:s0").unwrap();
            let class = CString::new("binder").unwrap();
            let call = CString::new("call").unwrap();
            let transfer = CString::new("transfer").unwrap();
            let target = CStr::from_ptr(context);
            let res1 = check_selinux(&source, target, &class, &call);
            let res2 = check_selinux(&source, target, &class, &transfer);
            if res1 != 0 || res2 != 0 {
                let ctx = CStr::from_ptr(context).to_string_lossy();
                error(&format!("fatal: the su you are using does not allow app (u:r:untrusted_app:s0) to connect to su ({ctx}) with binder.\n"));
                shizuku_selinux_freecon(context);
                return EXIT_FATAL_BINDER_BLOCKED_BY_SELINUX;
            }
            shizuku_selinux_freecon(context);
        }
    }
    info("info: starter begin\n");
    info("info: checking for existing server processes...\n");
    KILLED_COUNT.store(0, Ordering::Relaxed);
    shizuku_foreach_proc(visit_process);
    let killed = KILLED_COUNT.load(Ordering::Relaxed);
    if killed == 0 {
        info("info: no existing server process running\n");
    } else {
        info(&format!(
            "info: cleanly terminated {killed} existing process(es)\n"
        ));
        usleep(100_000);
    }
    if !apk_path.is_empty() {
        if let Ok(c) = CString::new(apk_path.as_str()) {
            if access(c.as_ptr(), R_OK) == 0 {
                info("info: use apk path from argv\n");
            }
        }
    }
    if apk_path.is_empty() {
        let exe = match fs::read_link("/proc/self/exe") {
            Ok(path) => path,
            Err(e) => {
                error(&format!("readlink: {e}\n"));
                return EXIT_READLINK;
            }
        };
        let exe = exe.to_string_lossy();
        if let Some(pos) = exe.find("/lib/") {
            apk_path = format!("{}/base.apk", &exe[..pos]);
        }
    }
    if apk_path.is_empty() {
        error("fatal: can't get path of manager\n");
        return EXIT_FATAL_PM_PATH;
    }
    info(&format!("info: apk path is {apk_path}\n"));
    let Ok(path) = CString::new(apk_path.as_str()) else {
        return EXIT_FATAL_PM_PATH;
    };
    if access(path.as_ptr(), R_OK) != 0 {
        error(&format!("fatal: can't access manager {apk_path}\n"));
        return EXIT_FATAL_PM_PATH;
    }
    info("info: starting server...\n");
    debug("start_server");
    start_server(&apk_path)
}
