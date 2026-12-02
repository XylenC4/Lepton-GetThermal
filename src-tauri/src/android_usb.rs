//! Android USB bridge.
//!
//! Android apps can't enumerate or open `/dev/bus/usb` themselves. The Kotlin
//! side (`UsbBridge.kt` in the generated Android project) finds the PureThermal
//! through `UsbManager`, asks the user for permission, opens it and passes the
//! connection's file descriptor here. Kotlin owns the `UsbDeviceConnection`;
//! libusb only wraps the fd and never closes it.
//!
//! Every `UsbStream` built on the fd holds an [`FdLease`] until libusb has
//! closed the device. When the camera goes away Kotlin first revokes the fd
//! (`nativeSetUsbFd(-1)`), then closes the connection only once
//! `nativeIsUsbFdInUse(fd)` is false, so Rust never uses a closed (or reused) fd.

use std::os::raw::c_void;
use std::sync::Mutex;

struct State {
    /// fd Kotlin currently offers (-1 = none).
    current: i32,
    /// fds of live leases (a multiset: one entry per lease).
    leased: Vec<i32>,
}

static STATE: Mutex<State> = Mutex::new(State { current: -1, leased: Vec::new() });

fn state() -> std::sync::MutexGuard<'static, State> {
    STATE.lock().unwrap_or_else(|e| e.into_inner())
}

/// Use of the Kotlin-owned fd. Kotlin won't close the fd while one exists.
pub struct FdLease {
    pub fd: i32,
}

impl Drop for FdLease {
    fn drop(&mut self) {
        let mut s = state();
        if let Some(i) = s.leased.iter().position(|&f| f == self.fd) {
            s.leased.swap_remove(i);
        }
        eprintln!("[lepton-getthermal] Android USB fd {} released", self.fd);
    }
}

/// Lease the current fd, if Kotlin offers one. Atomic with `nativeSetUsbFd`,
/// so a revoked fd can never be leased.
pub fn acquire() -> Option<FdLease> {
    let mut s = state();
    if s.current < 0 {
        return None;
    }
    let fd = s.current;
    s.leased.push(fd);
    Some(FdLease { fd })
}

/// Whether Kotlin offers an fd (camera attached and permission granted).
pub fn available() -> bool {
    state().current >= 0
}

/// `UsbBridge.nativeSetUsbFd(fd: Int)` (-1 = camera gone).
#[no_mangle]
pub extern "C" fn Java_com_lepton_1getthermal_dev_UsbBridge_nativeSetUsbFd(
    _env: *mut c_void,
    _class: *mut c_void,
    fd: i32,
) {
    eprintln!("[lepton-getthermal] Android USB fd: {fd}");
    state().current = fd;
}

/// `UsbBridge.nativeIsUsbFdInUse(fd: Int): Boolean`
#[no_mangle]
pub extern "C" fn Java_com_lepton_1getthermal_dev_UsbBridge_nativeIsUsbFdInUse(
    _env: *mut c_void,
    _class: *mut c_void,
    fd: i32,
) -> u8 {
    state().leased.contains(&fd) as u8
}
