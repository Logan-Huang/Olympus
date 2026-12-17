// IOAccelerator's optional driver statistics vary by OS, device and driver.
// Query only one property, checking every type. Unified memory is not dedicated VRAM.
use super::Reading;
use core_foundation::{
    base::{CFAllocatorRef, CFType, CFTypeRef, TCFType},
    dictionary::{CFDictionary, CFDictionaryRef, CFMutableDictionaryRef},
    number::CFNumber,
    string::{CFString, CFStringRef},
};
use std::ffi::c_char;
use std::ptr::null;

#[link(name = "IOKit", kind = "framework")]
unsafe extern "C" {
    fn IOServiceMatching(name: *const c_char) -> CFMutableDictionaryRef;
    fn IOServiceGetMatchingService(main_port: u32, matching: CFDictionaryRef) -> u32;
    fn IORegistryEntryCreateCFProperty(
        entry: u32,
        key: CFStringRef,
        allocator: CFAllocatorRef,
        options: u32,
    ) -> CFTypeRef;
    fn IOObjectRelease(object: u32) -> i32;
}

pub(super) struct Device(u32);

impl Device {
    pub fn open() -> Option<Self> {
        // SAFETY: a static NUL-terminated string and the default main port.
        // IOServiceGetMatchingService consumes the matching dictionary.
        let handle = unsafe {
            let matching = IOServiceMatching(c"IOAccelerator".as_ptr());
            if matching.is_null() {
                return None;
            }
            IOServiceGetMatchingService(0, matching)
        };
        (handle != 0).then_some(Self(handle))
    }

    pub fn sample(&self) -> Option<Reading> {
        let property = CFString::from_static_string("PerformanceStatistics");
        // SAFETY: the service is live for self's lifetime. The returned +1
        // reference is transferred exactly once to the Core Foundation wrapper.
        let values = unsafe {
            let raw =
                IORegistryEntryCreateCFProperty(self.0, property.as_concrete_TypeRef(), null(), 0);
            if raw.is_null() {
                return None;
            }
            CFType::wrap_under_create_rule(raw)
        }
        .downcast_into::<CFDictionary>()?;
        let key = CFString::from_static_string("Device Utilization %");
        let value = values.find(key.as_CFTypeRef())?;
        // SAFETY: the dictionary owns this CF property-list value and is retained above.
        let number = unsafe { CFType::wrap_under_get_rule(*value) }.downcast_into::<CFNumber>()?;
        Reading::checked("IOAccelerator", number.to_i64()?.try_into().ok()?, None)
    }
}

impl Drop for Device {
    fn drop(&mut self) {
        // SAFETY: self is the single owner of this service reference.
        unsafe {
            IOObjectRelease(self.0);
        }
    }
}
