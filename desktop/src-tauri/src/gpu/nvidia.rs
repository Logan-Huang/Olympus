// Optional NVML counters for device 0 on Windows x64. The DLL is not bundled.
// Use only the OS system directory, never PATH, a user preference or a working directory.
use super::Reading;
use std::{ffi::c_void, ptr::null_mut};
use windows_sys::Win32::{
    Foundation::{FreeLibrary, HMODULE},
    System::{
        LibraryLoader::{GetProcAddress, LOAD_LIBRARY_SEARCH_SYSTEM32, LoadLibraryExW},
        SystemInformation::GetSystemDirectoryW,
    },
};

type Handle = *mut c_void;
type Control = unsafe extern "C" fn() -> i32;
type ByIndex = unsafe extern "C" fn(u32, *mut Handle) -> i32;
type Utilization = unsafe extern "C" fn(Handle, *mut Rates) -> i32;
type MemoryInfo = unsafe extern "C" fn(Handle, *mut Memory) -> i32;

#[repr(C)]
#[derive(Default)]
struct Rates {
    gpu: u32,
    memory: u32,
}
// nvmlDeviceGetMemoryInfo with the original nvmlMemory_t ABI, not the v2 function.
#[repr(C)]
#[derive(Default)]
struct Memory {
    total: u64,
    free: u64,
    used: u64,
}

struct Library(HMODULE);

impl Library {
    fn load() -> Option<Self> {
        let mut dir = [0u16; 512];
        // SAFETY: GetSystemDirectoryW takes the length in wchar_t units.
        let size = unsafe { GetSystemDirectoryW(dir.as_mut_ptr(), dir.len() as u32) } as usize;
        if size == 0 || size >= dir.len() {
            return None;
        }
        let mut path = dir[..size].to_vec();
        path.extend(r"\nvml.dll".encode_utf16());
        path.push(0);
        // SAFETY: the full system DLL path is NUL-terminated. Restrict any
        // dependent-library search to System32 too. Never load a fallback path.
        let module =
            unsafe { LoadLibraryExW(path.as_ptr(), null_mut(), LOAD_LIBRARY_SEARCH_SYSTEM32) };
        if module.is_null() {
            None
        } else {
            Some(Self(module))
        }
    }
}

impl Drop for Library {
    fn drop(&mut self) {
        // SAFETY: ownership of one successful LoadLibraryExW reference.
        unsafe {
            FreeLibrary(self.0);
        }
    }
}

pub(super) struct Device {
    _library: Library,
    handle: Handle,
    shutdown: Control,
    utilization: Utilization,
    memory: MemoryInfo,
}

impl Device {
    pub fn open() -> Option<Self> {
        let lib = Library::load()?;
        macro_rules! bind {
            ($name:literal,$signature:ty) => {{
                let proc = GetProcAddress(lib.0, $name.as_ptr().cast())?;
                std::mem::transmute::<unsafe extern "system" fn() -> isize, $signature>(proc)
            }};
        }
        // SAFETY: names and prototypes are fixed to NVML's C API. Resolve all
        // symbols first. The worker retains the module until after nvmlShutdown.
        unsafe {
            let init = bind!(c"nvmlInit_v2", Control);
            let shutdown = bind!(c"nvmlShutdown", Control);
            let by_index = bind!(c"nvmlDeviceGetHandleByIndex_v2", ByIndex);
            let utilization = bind!(c"nvmlDeviceGetUtilizationRates", Utilization);
            let memory = bind!(c"nvmlDeviceGetMemoryInfo", MemoryInfo);
            if init() != 0 {
                return None;
            }
            let mut handle = null_mut();
            if by_index(0, &mut handle) != 0 || handle.is_null() {
                shutdown();
                return None;
            }
            Some(Self {
                _library: lib,
                handle,
                shutdown,
                utilization,
                memory,
            })
        }
    }
    pub fn sample(&self) -> Option<Reading> {
        let mut rates = Rates::default();
        let mut memory = Memory::default();
        // SAFETY: a valid NVML handle, initialized module and writable C structs.
        let sizes = unsafe {
            if (self.utilization)(self.handle, &mut rates) != 0 {
                return None;
            }
            ((self.memory)(self.handle, &mut memory) == 0).then_some((memory.used, memory.total))
        };
        Reading::checked("NVIDIA 0", rates.gpu, sizes)
    }
}

impl Drop for Device {
    fn drop(&mut self) {
        // SAFETY: the library is still loaded. One matching init succeeded.
        unsafe {
            (self.shutdown)();
        }
    }
}
