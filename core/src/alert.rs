//! Whether a high or low alert should currently be active.
//!
//! The comparison with the thresholds is not done here: it happens once, in
//! [`crate::threshold`], and arrives as a [`Band`]. This module only knows what an
//! alert means - a high alert needs the charger plugged in, a low alert needs it
//! out.
//!
//! The message text is deliberately absent. Each platform builds it from its own
//! resource file, because that is the only way it can be translated, and a core
//! that returned English would put the string back in code.

use crate::threshold::Band;

/// What should be showing right now.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct AlertState {
    pub high_active: bool,
    pub low_active: bool,
}

impl AlertState {
    pub fn any_active(&self) -> bool {
        self.high_active || self.low_active
    }
}

/// Decide which alerts apply to a reading.
///
/// `on_ac` is whether the charger is physically plugged in. It is not the same as
/// "charging": a laptop at 100% on mains is on AC power but not charging, and the
/// high alert is about the charger being connected, not about current flowing.
pub fn evaluate_alert(band: Band, on_ac: bool) -> AlertState {
    AlertState {
        high_active: on_ac && band == Band::High,
        low_active: !on_ac && band == Band::Low,
    }
}
