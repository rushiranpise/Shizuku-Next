use std::ffi::{c_int, c_void};
use std::ptr;

#[repr(C)]
struct Spake2Ctx {
    _private: [u8; 0],
}
#[repr(C)]
struct EvpAeadCtx {
    _private: [u8; 0],
}
#[repr(C)]
struct EvpAead {
    _private: [u8; 0],
}
#[repr(C)]
struct EvpMd {
    _private: [u8; 0],
}

unsafe extern "C" {
    fn SPAKE2_CTX_new(
        role: c_int,
        my_name: *const u8,
        my_name_len: usize,
        their_name: *const u8,
        their_name_len: usize,
    ) -> *mut Spake2Ctx;
    fn SPAKE2_CTX_free(ctx: *mut Spake2Ctx);
    fn SPAKE2_generate_msg(
        ctx: *mut Spake2Ctx,
        out: *mut u8,
        out_len: *mut usize,
        max_out: usize,
        password: *const u8,
        password_len: usize,
    ) -> c_int;
    fn SPAKE2_process_msg(
        ctx: *mut Spake2Ctx,
        out: *mut u8,
        out_len: *mut usize,
        max_out: usize,
        msg: *const u8,
        msg_len: usize,
    ) -> c_int;
    fn HKDF(
        out: *mut u8,
        out_len: usize,
        digest: *const EvpMd,
        secret: *const u8,
        secret_len: usize,
        salt: *const u8,
        salt_len: usize,
        info: *const u8,
        info_len: usize,
    ) -> c_int;
    fn EVP_sha256() -> *const EvpMd;
    fn EVP_aead_aes_128_gcm() -> *const EvpAead;
    fn EVP_AEAD_CTX_new(
        aead: *const EvpAead,
        key: *const u8,
        key_len: usize,
        tag_len: usize,
    ) -> *mut EvpAeadCtx;
    fn EVP_AEAD_CTX_free(ctx: *mut EvpAeadCtx);
    fn EVP_AEAD_nonce_length(aead: *const EvpAead) -> usize;
    fn EVP_AEAD_CTX_aead(ctx: *const EvpAeadCtx) -> *const EvpAead;
    fn EVP_AEAD_max_overhead(aead: *const EvpAead) -> usize;
    fn EVP_AEAD_CTX_seal(
        ctx: *const EvpAeadCtx,
        out: *mut u8,
        out_len: *mut usize,
        max_out: usize,
        nonce: *const u8,
        nonce_len: usize,
        input: *const u8,
        input_len: usize,
        ad: *const u8,
        ad_len: usize,
    ) -> c_int;
    fn EVP_AEAD_CTX_open(
        ctx: *const EvpAeadCtx,
        out: *mut u8,
        out_len: *mut usize,
        max_out: usize,
        nonce: *const u8,
        nonce_len: usize,
        input: *const u8,
        input_len: usize,
        ad: *const u8,
        ad_len: usize,
    ) -> c_int;
}

const MAX_SPAKE_MESSAGE: usize = 32;
const MAX_SPAKE_KEY: usize = 64;
const HKDF_KEY_LEN: usize = 16;
const TAG_LEN: usize = 0;
const CLIENT_NAME: &[u8] = b"adb pair client\0";
const SERVER_NAME: &[u8] = b"adb pair server\0";
const HKDF_INFO: &[u8] = b"adb pairing_auth aes-128-gcm key";

struct PairingContext {
    spake: *mut Spake2Ctx,
    message: [u8; MAX_SPAKE_MESSAGE],
    message_len: usize,
    cipher: *mut EvpAeadCtx,
    dec_sequence: u64,
    enc_sequence: u64,
}
impl Drop for PairingContext {
    fn drop(&mut self) {
        unsafe {
            if !self.spake.is_null() {
                SPAKE2_CTX_free(self.spake);
            }
            if !self.cipher.is_null() {
                EVP_AEAD_CTX_free(self.cipher);
            }
        }
    }
}

#[no_mangle]
/// Creates a pairing context and generates the local SPAKE2 message.
///
/// # Safety
/// `password` must be readable for `password_len` bytes, unless the length is zero.
pub unsafe extern "C" fn shizuku_pairing_new(
    is_client: bool,
    password: *const u8,
    password_len: usize,
) -> *mut c_void {
    if password.is_null() && password_len != 0 {
        return ptr::null_mut();
    }
    let (role, mine, theirs) = if is_client {
        (0, CLIENT_NAME, SERVER_NAME)
    } else {
        (1, SERVER_NAME, CLIENT_NAME)
    };
    let spake = SPAKE2_CTX_new(
        role,
        mine.as_ptr(),
        mine.len(),
        theirs.as_ptr(),
        theirs.len(),
    );
    if spake.is_null() {
        return ptr::null_mut();
    }
    let mut message = [0u8; MAX_SPAKE_MESSAGE];
    let mut message_len = 0usize;
    if SPAKE2_generate_msg(
        spake,
        message.as_mut_ptr(),
        &mut message_len,
        message.len(),
        if password_len == 0 {
            ptr::NonNull::<u8>::dangling().as_ptr()
        } else {
            password
        },
        password_len,
    ) != 1
        || message_len == 0
        || message_len > message.len()
    {
        SPAKE2_CTX_free(spake);
        return ptr::null_mut();
    }
    Box::into_raw(Box::new(PairingContext {
        spake,
        message,
        message_len,
        cipher: ptr::null_mut(),
        dec_sequence: 0,
        enc_sequence: 0,
    }))
    .cast()
}

#[no_mangle]
/// Copies the local SPAKE2 message into the caller's buffer.
///
/// # Safety
/// `handle` must be a live context returned by `shizuku_pairing_new`; `out` must be writable for `capacity` bytes.
pub unsafe extern "C" fn shizuku_pairing_msg(
    handle: *mut c_void,
    out: *mut u8,
    capacity: usize,
) -> isize {
    let Some(ctx) = handle.cast::<PairingContext>().as_ref() else {
        return -1;
    };
    if out.is_null() || capacity < ctx.message_len {
        return -1;
    }
    ptr::copy_nonoverlapping(ctx.message.as_ptr(), out, ctx.message_len);
    ctx.message_len as isize
}

#[no_mangle]
/// Processes the peer's SPAKE2 message and initializes the AEAD cipher.
///
/// # Safety
/// `handle` must be a live context; `their_msg` must be readable for `their_len` bytes.
pub unsafe extern "C" fn shizuku_pairing_init_cipher(
    handle: *mut c_void,
    their_msg: *const u8,
    their_len: usize,
) -> bool {
    let Some(ctx) = handle.cast::<PairingContext>().as_mut() else {
        return false;
    };
    if their_msg.is_null()
        || their_len == 0
        || their_len > MAX_SPAKE_MESSAGE
        || !ctx.cipher.is_null()
    {
        return false;
    }
    let mut material = [0u8; MAX_SPAKE_KEY];
    let mut material_len = 0usize;
    if SPAKE2_process_msg(
        ctx.spake,
        material.as_mut_ptr(),
        &mut material_len,
        material.len(),
        their_msg,
        their_len,
    ) != 1
        || material_len == 0
        || material_len > material.len()
    {
        return false;
    }
    let mut key = [0u8; HKDF_KEY_LEN];
    if HKDF(
        key.as_mut_ptr(),
        key.len(),
        EVP_sha256(),
        material.as_ptr(),
        material_len,
        ptr::null(),
        0,
        HKDF_INFO.as_ptr(),
        HKDF_INFO.len(),
    ) != 1
    {
        return false;
    }
    let cipher = EVP_AEAD_CTX_new(EVP_aead_aes_128_gcm(), key.as_ptr(), key.len(), TAG_LEN);
    if cipher.is_null() {
        return false;
    }
    ctx.cipher = cipher;
    true
}

unsafe fn crypt(
    handle: *mut c_void,
    input: *const u8,
    input_len: usize,
    out: *mut u8,
    out_capacity: usize,
    encrypt: bool,
) -> isize {
    let Some(ctx) = handle.cast::<PairingContext>().as_mut() else {
        return -1;
    };
    if ctx.cipher.is_null() || (input.is_null() && input_len != 0) || out.is_null() {
        return -1;
    }
    let aead = EVP_AEAD_CTX_aead(ctx.cipher);
    let nonce_len = EVP_AEAD_nonce_length(aead);
    if nonce_len < std::mem::size_of::<u64>() {
        return -1;
    }
    let overhead = if encrypt {
        EVP_AEAD_max_overhead(aead)
    } else {
        0
    };
    let needed = match input_len.checked_add(overhead) {
        Some(n) => n,
        None => return -1,
    };
    if out_capacity < needed {
        return -1;
    }
    let seq = if encrypt {
        ctx.enc_sequence
    } else {
        ctx.dec_sequence
    };
    let mut nonce = [0u8; 32];
    if nonce_len > nonce.len() {
        return -1;
    }
    nonce[..8].copy_from_slice(&seq.to_ne_bytes());
    let mut written = 0usize;
    let ok = if encrypt {
        EVP_AEAD_CTX_seal(
            ctx.cipher,
            out,
            &mut written,
            out_capacity,
            nonce.as_ptr(),
            nonce_len,
            input,
            input_len,
            ptr::null(),
            0,
        )
    } else {
        EVP_AEAD_CTX_open(
            ctx.cipher,
            out,
            &mut written,
            out_capacity,
            nonce.as_ptr(),
            nonce_len,
            input,
            input_len,
            ptr::null(),
            0,
        )
    };
    if ok != 1 {
        return -1;
    }
    if encrypt {
        ctx.enc_sequence = ctx.enc_sequence.wrapping_add(1);
    } else {
        ctx.dec_sequence = ctx.dec_sequence.wrapping_add(1);
    }
    written as isize
}

#[no_mangle]
/// Encrypts a message and advances the send sequence on success.
///
/// # Safety
/// `handle` must be initialized; `input` and `out` must cover their respective lengths.
pub unsafe extern "C" fn shizuku_pairing_encrypt(
    h: *mut c_void,
    input: *const u8,
    len: usize,
    out: *mut u8,
    cap: usize,
) -> isize {
    crypt(h, input, len, out, cap, true)
}
#[no_mangle]
/// Decrypts a message and advances the receive sequence on success.
///
/// # Safety
/// `handle` must be initialized; `input` and `out` must cover their respective lengths.
pub unsafe extern "C" fn shizuku_pairing_decrypt(
    h: *mut c_void,
    input: *const u8,
    len: usize,
    out: *mut u8,
    cap: usize,
) -> isize {
    crypt(h, input, len, out, cap, false)
}
#[no_mangle]
/// Destroys a pairing context.
///
/// # Safety
/// `handle` must be null or a live context returned by `shizuku_pairing_new`, and must not be used again.
pub unsafe extern "C" fn shizuku_pairing_destroy(handle: *mut c_void) {
    if !handle.is_null() {
        drop(Box::from_raw(handle.cast::<PairingContext>()));
    }
}
