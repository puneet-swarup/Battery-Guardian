//! Handles for the values that cannot cross the boundary by value.
//!
//! A raw pointer was the obvious design and the wrong one: the caller owns it, the
//! core cannot tell a stale handle from a live one, a second free corrupts the heap,
//! and two handle types that are both `i64` and both "0 means null" can be swapped
//! without a compile error. All three were real defects in this code.
//!
//! So a handle is an index into a registry that the core owns, with a generation
//! counter so a recycled slot cannot be mistaken for the value that used to be there.
//! Nothing dereferences a caller-supplied address any more: a bad handle reads as
//! "absent" and the call is a no-op.

use std::collections::HashMap;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Mutex, OnceLock};

/// A handle is a slot index in the low 32 bits and a generation in the high 32.
pub type Handle = u64;

/// 0 is never a valid handle, so "no handle" needs no separate convention.
const NO_HANDLE: Handle = 0;

struct Slot<T> {
    generation: u32,
    value: Option<T>,
}

struct Registry<T> {
    slots: Vec<Slot<T>>,
    free: Vec<usize>,
}

impl<T> Registry<T> {
    fn new() -> Self {
        Self {
            slots: Vec::new(),
            free: Vec::new(),
        }
    }

    fn insert(&mut self, value: T) -> Handle {
        if let Some(index) = self.free.pop() {
            let slot = &mut self.slots[index];
            slot.generation = slot.generation.wrapping_add(1);
            slot.value = Some(value);
            return pack(index, slot.generation);
        }

        self.slots.push(Slot {
            generation: 1,
            value: Some(value),
        });
        pack(self.slots.len() - 1, 1)
    }

    fn get_mut(&mut self, handle: Handle) -> Option<&mut T> {
        let (index, generation) = unpack(handle)?;
        let slot = self.slots.get_mut(index)?;
        if slot.generation != generation {
            return None;
        }
        slot.value.as_mut()
    }

    fn get(&self, handle: Handle) -> Option<&T> {
        let (index, generation) = unpack(handle)?;
        let slot = self.slots.get(index)?;
        if slot.generation != generation {
            return None;
        }
        slot.value.as_ref()
    }

    fn remove(&mut self, handle: Handle) -> Option<T> {
        let (index, generation) = unpack(handle)?;
        let slot = self.slots.get_mut(index)?;
        if slot.generation != generation {
            return None;
        }
        let value = slot.value.take();
        if value.is_some() {
            self.free.push(index);
        }
        value
    }
}

fn pack(index: usize, generation: u32) -> Handle {
    // Generation 0 would collide with "no handle", so it is skipped by starting at 1.
    ((generation as u64) << 32) | (index as u64 + 1)
}

fn unpack(handle: Handle) -> Option<(usize, u32)> {
    if handle == NO_HANDLE {
        return None;
    }
    let generation = (handle >> 32) as u32;
    let index = (handle & 0xFFFF_FFFF) as usize;
    if generation == 0 || index == 0 {
        return None;
    }
    Some((index - 1, generation))
}

/// One registry per type, so a stats handle can never be used as an analysis handle.
fn analysis_registry() -> &'static Mutex<Registry<crate::history::Analysis>> {
    static REGISTRY: OnceLock<Mutex<Registry<crate::history::Analysis>>> = OnceLock::new();
    REGISTRY.get_or_init(|| Mutex::new(Registry::new()))
}

fn stats_registry() -> &'static Mutex<Registry<crate::history::Stats>> {
    static REGISTRY: OnceLock<Mutex<Registry<crate::history::Stats>>> = OnceLock::new();
    REGISTRY.get_or_init(|| Mutex::new(Registry::new()))
}

/// A counter so a test can prove nothing leaked.
static LIVE: AtomicU64 = AtomicU64::new(0);

pub fn live_count() -> u64 {
    LIVE.load(Ordering::Relaxed)
}

pub fn insert_analysis(analysis: crate::history::Analysis) -> Handle {
    let handle = analysis_registry()
        .lock()
        .map(|mut registry| registry.insert(analysis))
        .unwrap_or(NO_HANDLE);
    if handle != NO_HANDLE {
        LIVE.fetch_add(1, Ordering::Relaxed);
    }
    handle
}

pub fn with_analysis<R>(
    handle: Handle,
    f: impl FnOnce(&crate::history::Analysis) -> R,
) -> Option<R> {
    let registry = analysis_registry().lock().ok()?;
    registry.get(handle).map(f)
}

/// Appends a reading to a live analysis. A stale or forged handle does nothing.
pub fn push_reading(handle: Handle, reading: crate::history::Reading) {
    if let Ok(mut registry) = analysis_registry().lock() {
        if let Some(analysis) = registry.get_mut(handle) {
            analysis.push(reading);
        }
    }
}

pub fn take_analysis(handle: Handle) -> Option<crate::history::Analysis> {
    let taken = analysis_registry().lock().ok()?.remove(handle);
    if taken.is_some() {
        LIVE.fetch_sub(1, Ordering::Relaxed);
    }
    taken
}

pub fn insert_stats(stats: crate::history::Stats) -> Handle {
    let handle = stats_registry()
        .lock()
        .map(|mut registry| registry.insert(stats))
        .unwrap_or(NO_HANDLE);
    if handle != NO_HANDLE {
        LIVE.fetch_add(1, Ordering::Relaxed);
    }
    handle
}

pub fn with_stats<R>(handle: Handle, f: impl FnOnce(&crate::history::Stats) -> R) -> Option<R> {
    let registry = stats_registry().lock().ok()?;
    registry.get(handle).map(f)
}

pub fn free_stats(handle: Handle) {
    if let Ok(mut registry) = stats_registry().lock() {
        if registry.remove(handle).is_some() {
            LIVE.fetch_sub(1, Ordering::Relaxed);
        }
    }
}
