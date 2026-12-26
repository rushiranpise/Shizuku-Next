#[cfg(target_os = "android")]
mod adb_pairing;
mod misc;
mod selinux;
#[cfg(target_os = "android")]
mod starter;

use std::ffi::CStr;
use std::fs::OpenOptions;
use std::io::{self, Write};
use std::os::raw::c_char;
use std::path::Path;

/// Mirrors the original native helper: its argument is a cgroup directory,
/// not the cgroup.procs file itself.
fn write_pid_to_cgroup(cgroup: &str, pid: i32) -> io::Result<()> {
    if cgroup.is_empty() || pid <= 0 {
        return Err(io::Error::new(
            io::ErrorKind::InvalidInput,
            "cgroup path and PID must be valid",
        ));
    }

    let procs = Path::new(cgroup).join("cgroup.procs");
    let mut file = OpenOptions::new().write(true).append(true).open(procs)?;
    writeln!(file, "{pid}")
}

/// Adds a process to the specified cgroup.
///
/// The C ABI is intentionally small so existing C++ call sites remain stable.
/// Returns 1 on success and 0 on failure.
///
/// # Safety
///
/// If non-null, `cgroup` must point to a valid NUL-terminated C string that
/// remains readable for the duration of this call.
#[no_mangle]
pub unsafe extern "C" fn shizuku_switch_cgroup(cgroup: *const c_char, pid: i32) -> u8 {
    if cgroup.is_null() || pid <= 0 {
        return 0;
    }

    let cgroup = match unsafe { CStr::from_ptr(cgroup) }.to_str() {
        Ok(path) if !path.is_empty() => path,
        _ => return 0,
    };

    u8::from(write_pid_to_cgroup(cgroup, pid).is_ok())
}

#[cfg(test)]
mod tests {
    use super::write_pid_to_cgroup;
    use std::fs;
    use std::path::PathBuf;
    use std::sync::atomic::{AtomicUsize, Ordering};

    static NEXT_ID: AtomicUsize = AtomicUsize::new(0);

    struct TestCgroup(PathBuf);

    impl TestCgroup {
        fn new(contents: &str) -> Self {
            let id = NEXT_ID.fetch_add(1, Ordering::Relaxed);
            let path = std::env::temp_dir().join(format!(
                "shizuku-cgroup-test-{}-{id}",
                std::process::id()
            ));
            fs::create_dir(&path).expect("create test cgroup directory");
            fs::write(path.join("cgroup.procs"), contents).expect("create cgroup.procs");
            Self(path)
        }

        fn path(&self) -> &str {
            self.0.to_str().expect("temporary path is UTF-8")
        }
    }

    impl Drop for TestCgroup {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.0);
        }
    }

    #[test]
    fn appends_pid_to_cgroup_procs() {
        let cgroup = TestCgroup::new("existing\n");
        write_pid_to_cgroup(cgroup.path(), 1234).unwrap();
        assert_eq!(
            fs::read_to_string(cgroup.0.join("cgroup.procs")).unwrap(),
            "existing\n1234\n"
        );
    }

    #[test]
    fn rejects_invalid_pid() {
        let cgroup = TestCgroup::new("");
        assert!(write_pid_to_cgroup(cgroup.path(), 0).is_err());
    }

    #[test]
    fn reports_missing_cgroup_procs() {
        let id = NEXT_ID.fetch_add(1, Ordering::Relaxed);
        let missing = std::env::temp_dir().join(format!(
            "shizuku-cgroup-missing-{}-{id}",
            std::process::id()
        ));
        fs::create_dir(&missing).unwrap();
        assert!(write_pid_to_cgroup(missing.to_str().unwrap(), 1234).is_err());
        fs::remove_dir_all(missing).unwrap();
    }
}
