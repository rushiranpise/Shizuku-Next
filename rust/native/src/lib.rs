use std::ffi::CStr;
use std::fs::OpenOptions;
use std::io::{self, Write};
use std::os::raw::c_char;

fn write_pid_to_cgroup(path: &str, pid: i32) -> io::Result<()> {
    if path.is_empty() || pid <= 0 {
        return Err(io::Error::new(
            io::ErrorKind::InvalidInput,
            "cgroup path and PID must be valid",
        ));
    }

    let mut file = OpenOptions::new().write(true).append(true).open(path)?;
    writeln!(file, "{pid}")
}

/// Moves a process into a cgroup by writing its PID to cgroup.procs.
///
/// Returns 1 on success and 0 on failure. The function is exposed through a
/// narrow C ABI so the existing C++ starter can keep its current call sites.
#[no_mangle]
pub unsafe extern "C" fn shizuku_switch_cgroup(path: *const c_char, pid: i32) -> u8 {
    if path.is_null() || pid <= 0 {
        return 0;
    }

    let path = match unsafe { CStr::from_ptr(path) }.to_str() {
        Ok(path) if !path.is_empty() => path,
        _ => return 0,
    };

    u8::from(write_pid_to_cgroup(path, pid).is_ok())
}

#[cfg(test)]
mod tests {
    use super::write_pid_to_cgroup;
    use std::fs;
    use std::path::PathBuf;
    use std::sync::atomic::{AtomicUsize, Ordering};

    static NEXT_ID: AtomicUsize = AtomicUsize::new(0);

    struct TestFile(PathBuf);

    impl TestFile {
        fn new(contents: &str) -> Self {
            let id = NEXT_ID.fetch_add(1, Ordering::Relaxed);
            let path = std::env::temp_dir().join(format!(
                "shizuku-cgroup-test-{}-{id}",
                std::process::id()
            ));
            fs::write(&path, contents).expect("create test cgroup file");
            Self(path)
        }
    }

    impl Drop for TestFile {
        fn drop(&mut self) {
            let _ = fs::remove_file(&self.0);
        }
    }

    #[test]
    fn appends_pid_and_newline() {
        let file = TestFile::new("existing\n");
        write_pid_to_cgroup(file.0.to_str().unwrap(), 1234).unwrap();
        assert_eq!(fs::read_to_string(&file.0).unwrap(), "existing\n1234\n");
    }

    #[test]
    fn rejects_invalid_pid() {
        let file = TestFile::new("");
        assert!(write_pid_to_cgroup(file.0.to_str().unwrap(), 0).is_err());
    }

    #[test]
    fn reports_missing_cgroup_file() {
        let missing = std::env::temp_dir().join(format!(
            "shizuku-cgroup-missing-{}",
            std::process::id()
        ));
        assert!(write_pid_to_cgroup(missing.to_str().unwrap(), 1234).is_err());
    }
}
