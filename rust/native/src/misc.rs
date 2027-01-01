use std::ffi::OsStr;
use std::ffi::{CStr, CString};
use std::fs;
use std::io::{self, Read, Write};
use std::os::raw::{c_char, c_int, c_void};
use std::os::unix::ffi::OsStrExt;
use std::os::unix::fs::{OpenOptionsExt, PermissionsExt};
use std::path::PathBuf;

unsafe extern "C" {
    fn setns(fd: c_int, nstype: c_int) -> c_int;
    fn getpid() -> c_int;
    fn open(path: *const c_char, flags: c_int, ...) -> c_int;
    fn close(fd: c_int) -> c_int;
    fn read(fd: c_int, buf: *mut c_void, count: usize) -> isize;
    fn access(path: *const c_char, mode: c_int) -> c_int;
}
const O_RDONLY: c_int = 0;
const R_OK: c_int = 4;

fn proc_path(pid: i32, leaf: &str) -> PathBuf {
    PathBuf::from(format!("/proc/{pid}/{leaf}"))
}

fn read_proc(pid: i32, leaf: &str) -> io::Result<Vec<u8>> {
    let file = fs::File::open(proc_path(pid, leaf))?;
    let mut bytes = Vec::new();
    file.take(4096).read_to_end(&mut bytes)?;
    Ok(bytes)
}

fn is_server(pid: i32, target: Option<&str>) -> bool {
    if pid <= 1 || pid == unsafe { getpid() } {
        return false;
    }
    let matches =
        |s: &str| s == "shizuku_server" || s == "shizuku_serve" || target.is_some_and(|t| s == t);
    if let Ok(bytes) = read_proc(pid, "comm") {
        let s = String::from_utf8_lossy(&bytes);
        if matches(s.trim()) {
            return true;
        }
    }
    if let Ok(bytes) = read_proc(pid, "cmdline") {
        let s = String::from_utf8_lossy(&bytes).replace('\0', " ");
        if s.contains("rikka.shizuku.server.ShizukuService")
            || s.contains("--nice-name=shizuku_server")
            || s.contains("shizuku_server")
            || target.is_some_and(|t| !t.is_empty() && s.contains(t))
        {
            return true;
        }
    }
    if let Ok(bytes) = read_proc(pid, "stat") {
        let s = String::from_utf8_lossy(&bytes);
        if let (Some(a), Some(b)) = (s.find('('), s.rfind(')')) {
            if b > a && matches(&s[a + 1..b]) {
                return true;
            }
        }
    }
    false
}

#[no_mangle]
/// Reads at most `size - 1` bytes from a file descriptor and NUL-terminates `buf`.
///
/// # Safety
/// `buf` must be writable for `size` bytes, and `fd` must be a valid descriptor.
pub unsafe extern "C" fn shizuku_fdgets(buf: *mut c_char, size: usize, fd: c_int) -> isize {
    if buf.is_null() || size == 0 {
        return -1;
    }
    *buf = 0;
    loop {
        let n = read(fd, buf.cast(), size - 1);
        if n < 0 && std::io::Error::last_os_error().kind() == io::ErrorKind::Interrupted {
            continue;
        }
        if n < 0 {
            return -1;
        }
        *buf.add(n as usize) = 0;
        return n;
    }
}

#[no_mangle]
/// Copies a process command line into a caller-provided buffer.
///
/// # Safety
/// `name` must be writable for `size` bytes when `size` is nonzero.
pub unsafe extern "C" fn shizuku_get_proc_name(
    pid: c_int,
    name: *mut c_char,
    size: usize,
) -> c_int {
    if name.is_null() || size == 0 || pid <= 0 {
        return 1;
    }
    *name = 0;
    match read_proc(pid, "cmdline") {
        Ok(mut data) => {
            data.truncate(size - 1);
            std::ptr::copy_nonoverlapping(data.as_ptr(), name.cast(), data.len());
            *name.add(data.len()) = 0;
            0
        }
        Err(_) => 1,
    }
}

#[no_mangle]
/// Checks whether a PID appears to belong to the Shizuku server.
///
/// # Safety
/// `target` must be null or point to a valid NUL-terminated C string.
pub unsafe extern "C" fn shizuku_is_shizuku_server(pid: c_int, target: *const c_char) -> c_int {
    let target = if target.is_null() {
        None
    } else {
        CStr::from_ptr(target).to_str().ok()
    };
    if is_server(pid, target) {
        1
    } else {
        0
    }
}

#[no_mangle]
/// Returns whether a NUL-terminated string contains only decimal digits.
///
/// # Safety
/// `s` must be null or point to a valid NUL-terminated C string.
pub unsafe extern "C" fn shizuku_is_num(s: *const c_char) -> c_int {
    if s.is_null() {
        return 0;
    }
    let bytes = CStr::from_ptr(s).to_bytes();
    if bytes.iter().all(u8::is_ascii_digit) {
        1
    } else {
        0
    }
}

#[no_mangle]
/// Copies a file and preserves its permission bits.
///
/// # Safety
/// `src` and `dst` must point to valid NUL-terminated C strings.
pub unsafe extern "C" fn shizuku_copyfile(src: *const c_char, dst: *const c_char) -> c_int {
    if src.is_null() || dst.is_null() {
        return -1;
    }
    let src = PathBuf::from(OsStr::from_bytes(CStr::from_ptr(src).to_bytes()));
    let dst = PathBuf::from(OsStr::from_bytes(CStr::from_ptr(dst).to_bytes()));
    let mut created_destination = false;
    let result = (|| -> io::Result<()> {
        let mut input = fs::File::open(&src)?;
        let metadata = input.metadata()?;
        let mut output = fs::OpenOptions::new()
            .write(true)
            .create(true)
            .truncate(true)
            .mode(metadata.permissions().mode())
            .open(&dst)?;
        created_destination = true;
        let copied = io::copy(&mut input, &mut output)?;
        if copied != metadata.len() {
            return Err(io::Error::new(
                io::ErrorKind::UnexpectedEof,
                "source file changed while copying",
            ));
        }
        output.flush()
    })();
    if result.is_err() {
        if created_destination {
            let _ = fs::remove_file(&dst);
        }
        return -1;
    }
    0
}

#[no_mangle]
/// Searches a memory range for a byte sequence and returns its address, or zero.
///
/// # Safety
/// `start..end` and `value..value + size` must both be valid readable memory ranges.
pub unsafe extern "C" fn shizuku_memsearch(
    start: usize,
    end: usize,
    value: *const c_void,
    size: usize,
) -> usize {
    if value.is_null()
        || size == 0
        || size > isize::MAX as usize
        || start >= end
        || size > end - start
    {
        return 0;
    }
    let last = end - size;
    let mut at = start;
    while at <= last {
        if std::slice::from_raw_parts(at as *const u8, size)
            == std::slice::from_raw_parts(value.cast::<u8>(), size)
        {
            return at;
        }
        if at == usize::MAX {
            break;
        }
        at += 1;
    }
    0
}

#[no_mangle]
/// Switches the calling thread into the mount namespace of `pid`.
///
/// # Safety
/// The caller must have the privileges required by `setns`; namespace changes affect the calling thread.
pub unsafe extern "C" fn shizuku_switch_mnt_ns(pid: c_int) -> c_int {
    if pid <= 0 {
        return -1;
    }
    let path = match CString::new(format!("/proc/{pid}/ns/mnt")) {
        Ok(p) => p,
        Err(_) => return -1,
    };
    if access(path.as_ptr(), R_OK) != 0 {
        return -1;
    }
    let fd = open(path.as_ptr(), O_RDONLY);
    if fd < 0 {
        return -1;
    }
    let result = setns(fd, 0);
    close(fd);
    result
}

#[no_mangle]
/// Calls `callback` once for each numeric process directory in `/proc`.
///
/// # Safety
/// `callback` must be a valid function pointer and must not unwind across the C ABI.
pub unsafe extern "C" fn shizuku_foreach_proc(callback: Option<unsafe extern "C" fn(c_int)>) {
    let Some(callback) = callback else { return };
    let Ok(entries) = fs::read_dir("/proc") else {
        return;
    };
    for entry in entries.flatten() {
        let name = entry.file_name();
        let Some(name) = name.to_str() else { continue };
        if name.is_empty() || !name.bytes().all(|b| b.is_ascii_digit()) {
            continue;
        }
        if let Ok(pid) = name.parse::<i32>() {
            callback(pid);
        }
    }
}

#[no_mangle]
/// Trims ASCII whitespace from a mutable NUL-terminated string in place.
///
/// # Safety
/// `s` must be null or point to a writable NUL-terminated string.
pub unsafe extern "C" fn shizuku_trim(s: *mut c_char) -> *mut c_char {
    if s.is_null() {
        return std::ptr::null_mut();
    }
    let bytes = CStr::from_ptr(s).to_bytes();
    let start = bytes
        .iter()
        .position(|b| !b.is_ascii_whitespace())
        .unwrap_or(bytes.len());
    let end = bytes
        .iter()
        .rposition(|b| !b.is_ascii_whitespace())
        .map_or(start, |i| i + 1);
    std::ptr::copy(bytes[start..end].as_ptr(), s.cast(), end - start);
    *s.add(end - start) = 0;
    s
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::ffi::CString;

    #[test]
    fn recognizes_numeric_process_names() {
        let numeric = CString::new("12345").unwrap();
        let mixed = CString::new("12x45").unwrap();
        let empty = CString::new("").unwrap();
        unsafe {
            assert_eq!(shizuku_is_num(numeric.as_ptr()), 1);
            assert_eq!(shizuku_is_num(mixed.as_ptr()), 0);
            assert_eq!(shizuku_is_num(empty.as_ptr()), 1);
        }
    }

    #[test]
    fn trims_ascii_whitespace_in_place() {
        let mut value = b" \tShizuku server \n\0".to_vec();
        unsafe {
            let result = shizuku_trim(value.as_mut_ptr().cast());
            assert_eq!(CStr::from_ptr(result).to_bytes(), b"Shizuku server");
        }
    }

    #[test]
    fn finds_a_match_that_ends_at_the_search_boundary() {
        let haystack = b"prefix-target";
        let needle = b"target";
        let start = haystack.as_ptr() as usize;
        let found = unsafe {
            shizuku_memsearch(
                start,
                start + haystack.len(),
                needle.as_ptr().cast(),
                needle.len(),
            )
        };
        assert_eq!(found, start + 7);
    }

    #[test]
    fn copies_file_contents() {
        let root = std::env::temp_dir().join(format!("shizuku-copy-test-{}", std::process::id()));
        fs::create_dir_all(&root).unwrap();
        let source = root.join("source");
        let destination = root.join("destination");
        fs::write(&source, b"native helper").unwrap();
        let source = CString::new(source.as_os_str().as_bytes()).unwrap();
        let destination = CString::new(destination.as_os_str().as_bytes()).unwrap();
        unsafe {
            assert_eq!(shizuku_copyfile(source.as_ptr(), destination.as_ptr()), 0);
        }
        assert_eq!(
            fs::read(root.join("destination")).unwrap(),
            b"native helper"
        );
        fs::remove_dir_all(root).unwrap();
    }
}
