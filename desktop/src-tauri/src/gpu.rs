// Optional host counters. Driver calls never run on the server/launcher path or UI thread.
// No system helpers, network access, arbitrary module names or increased privileges.
use serde::Serialize;
use std::{
    sync::{
        Arc, Mutex,
        mpsc::{SyncSender, sync_channel},
    },
    time::{Duration, Instant},
};

#[cfg(target_os = "macos")]
#[path = "gpu/apple.rs"]
mod platform;

#[cfg(windows)]
#[path = "gpu/nvidia.rs"]
mod platform;

#[derive(Clone, Copy, Serialize, Debug)]
#[serde(rename_all = "camelCase")]
pub struct Reading {
    source: &'static str,
    percent: u32,
    vram_used_bytes: Option<u64>,
    vram_total_bytes: Option<u64>,
}

impl Reading {
    fn checked(source: &'static str, percent: u32, memory: Option<(u64, u64)>) -> Option<Self> {
        if percent > 100 {
            return None;
        }
        let valid = memory.filter(|&(used, total)| total > 0 && used <= total && total < 1 << 52);
        Some(Self {
            source,
            percent,
            vram_used_bytes: valid.map(|v| v.0),
            vram_total_bytes: valid.map(|v| v.1),
        })
    }
}

pub struct Probe {
    request: SyncSender<()>,
    reading: Arc<Mutex<Option<(Instant, Reading)>>>,
}

impl Probe {
    #[cfg(not(any(target_os = "macos", windows)))]
    pub fn start() -> Option<Self> {
        None
    }

    #[cfg(any(target_os = "macos", windows))]
    pub fn start() -> Option<Self> {
        let (request, requests) = sync_channel(1);
        let reading = Arc::new(Mutex::new(None));
        let shared = reading.clone();
        std::thread::Builder::new()
            .name("gpu-counters".into())
            .spawn(move || {
                let Some(device) = platform::Device::open() else {
                    return;
                };
                while requests.recv().is_ok() {
                    let sample = device.sample().map(|value| (Instant::now(), value));
                    let Ok(mut last) = shared.lock() else { return };
                    *last = sample;
                }
            })
            .ok()?;
        Some(Self { request, reading })
    }

    pub fn latest(&self) -> Option<Reading> {
        let _ = self.request.try_send(());
        let (time, value) = self.reading.try_lock().ok()?.as_ref().copied()?;
        (time.elapsed() < Duration::from_secs(5)).then_some(value)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn omitted_or_invalid_driver_metrics_are_never_reported_as_zero() {
        assert!(Reading::checked("test", 101, None).is_none());
        for memory in [None, Some((50, 0)), Some((100, 99)), Some((1, u64::MAX))] {
            let data = Reading::checked("test", 42, memory).unwrap();
            assert!(data.vram_used_bytes.is_none() && data.vram_total_bytes.is_none());
        }
        let data = Reading::checked("test", 0, Some((0, 2048))).unwrap();
        assert_eq!(data.vram_used_bytes, Some(0));
        let (request, _) = sync_channel(1);
        let reading = Arc::new(Mutex::new(Some((
            Instant::now() - Duration::from_secs(6),
            data,
        ))));
        assert!(Probe { request, reading }.latest().is_none());
    }

    #[test]
    #[cfg(any(target_os = "macos", windows))]
    #[ignore = "Runs a local hardware check only on machines with supported driver counters"]
    fn installed_device() {
        let probe = Probe::start().unwrap();
        for _ in 0..50 {
            if let Some(value) = probe.latest() {
                println!("Available GPU counters {value:?}");
                return;
            }
            std::thread::sleep(Duration::from_millis(100));
        }
        panic!("The selected graphics driver did not expose a utilization sample");
    }
}
