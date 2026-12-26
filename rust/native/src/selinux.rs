use std::ffi::{c_char, c_int, c_void, CStr, CString};
use std::fs::OpenOptions;
use std::io::{Read, Write};
use std::sync::OnceLock;

type Getcon = unsafe extern "C" fn(*mut *mut c_char) -> c_int;
type Setcon = unsafe extern "C" fn(*const c_char) -> c_int;
type Setfilecon = unsafe extern "C" fn(*const c_char, *const c_char) -> c_int;
type CheckAccess = unsafe extern "C" fn(
    *const c_char,
    *const c_char,
    *const c_char,
    *const c_char,
    *mut c_void,
) -> c_int;
type Freecon = unsafe extern "C" fn(*mut c_char);
unsafe extern "C" {
    fn dlopen(name: *const c_char, flags: c_int) -> *mut c_void;
    fn dlsym(handle: *mut c_void, name: *const c_char) -> *mut c_void;
    fn free(ptr: *mut c_void);
    fn strdup(value: *const c_char) -> *mut c_char;
    fn setxattr(
        path: *const c_char,
        name: *const c_char,
        value: *const c_void,
        size: usize,
        flags: c_int,
    ) -> c_int;
}
const RTLD_LAZY: c_int = 1;
const RTLD_LOCAL: c_int = 0;

#[derive(Clone, Copy, Default)]
struct Api {
    getcon: Option<Getcon>,
    setcon: Option<Setcon>,
    setfilecon: Option<Setfilecon>,
    check: Option<CheckAccess>,
    freecon: Option<Freecon>,
}
static API: OnceLock<Api> = OnceLock::new();

unsafe fn symbol<T: Copy>(handle: *mut c_void, name: &'static [u8]) -> Option<T> {
    let p = dlsym(handle, name.as_ptr().cast());
    if p.is_null() {
        None
    } else {
        Some(std::mem::transmute_copy(&p))
    }
}
fn api() -> Api {
    *API.get_or_init(|| unsafe {
        let name = b"libselinux.so\0";
        let handle = dlopen(name.as_ptr().cast(), RTLD_LAZY | RTLD_LOCAL);
        if handle.is_null() {
            return Api::default();
        }
        Api {
            getcon: symbol(handle, b"getcon\0"),
            setcon: symbol(handle, b"setcon\0"),
            setfilecon: symbol(handle, b"setfilecon\0"),
            check: symbol(handle, b"selinux_check_access\0"),
            freecon: symbol(handle, b"freecon\0"),
        }
    })
}

#[no_mangle]
pub extern "C" fn shizuku_selinux_init() {
    let _ = api();
}

#[no_mangle]
/// Obtains the current SELinux context.
///
/// # Safety
/// `out` must point to writable storage for one `char` pointer.
pub unsafe extern "C" fn shizuku_selinux_getcon(out: *mut *mut c_char) -> c_int {
    if out.is_null() {
        return -1;
    }
    *out = std::ptr::null_mut();
    if let Some(f) = api().getcon {
        return f(out);
    }
    let file = match OpenOptions::new()
        .read(true)
        .open("/proc/self/attr/current")
    {
        Ok(f) => f,
        Err(_) => return -1,
    };
    let mut bytes = Vec::new();
    if file.take(65536).read_to_end(&mut bytes).is_err() {
        return -1;
    }
    while bytes.last().is_some_and(|b| *b == 0 || *b == b'\n') {
        bytes.pop();
    }
    let value = match CString::new(bytes) {
        Ok(v) => v,
        Err(_) => return -1,
    };
    if value.as_bytes().is_empty() {
        return 0;
    }
    *out = strdup(value.as_ptr());
    if (*out).is_null() {
        return -1;
    }
    0
}

#[no_mangle]
/// Sets the current SELinux context.
///
/// # Safety
/// `ctx` must point to a valid NUL-terminated C string.
pub unsafe extern "C" fn shizuku_selinux_setcon(ctx: *const c_char) -> c_int {
    if ctx.is_null() {
        return -1;
    }
    if let Some(f) = api().setcon {
        return f(ctx);
    }
    let bytes = CStr::from_ptr(ctx).to_bytes();
    let mut value = bytes.to_vec();
    value.push(0);
    match OpenOptions::new()
        .write(true)
        .open("/proc/self/attr/current")
        .and_then(|mut f| f.write_all(&value))
    {
        Ok(()) => 0,
        Err(_) => -1,
    }
}

#[no_mangle]
/// Sets the SELinux context of a filesystem object.
///
/// # Safety
/// `path` and `ctx` must point to valid NUL-terminated C strings.
pub unsafe extern "C" fn shizuku_selinux_setfilecon(
    path: *const c_char,
    ctx: *const c_char,
) -> c_int {
    if path.is_null() || ctx.is_null() {
        return -1;
    }
    if let Some(f) = api().setfilecon {
        return f(path, ctx);
    }
    let name = b"security.selinux\0";
    setxattr(
        path,
        name.as_ptr().cast(),
        ctx.cast(),
        CStr::from_ptr(ctx).to_bytes_with_nul().len(),
        0,
    )
}

#[no_mangle]
/// Checks a SELinux access decision through `libselinux` when available.
///
/// # Safety
/// The four string arguments must be valid NUL-terminated C strings; `audit` may be null.
pub unsafe extern "C" fn shizuku_selinux_check_access(
    s: *const c_char,
    t: *const c_char,
    class: *const c_char,
    perm: *const c_char,
    audit: *mut c_void,
) -> c_int {
    match api().check {
        Some(f) => f(s, t, class, perm, audit),
        None => 0,
    }
}

#[no_mangle]
/// Releases a context returned by `shizuku_selinux_getcon`.
///
/// # Safety
/// `p` must be null or a context pointer returned by the matching allocator.
pub unsafe extern "C" fn shizuku_selinux_freecon(p: *mut c_char) {
    if p.is_null() {
        return;
    }
    if let Some(f) = api().freecon {
        f(p);
    } else {
        free(p.cast());
    }
}
