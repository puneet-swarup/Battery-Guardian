//! Whether the relay should switch, given where the reading sits.
//!
//! Level-based, not edge-based, on purpose: the plug must end up correct even if
//! the app missed the moment a level was crossed - while it was starting, or
//! asleep. An alert wants the edge; a switch wants the level.

use crate::threshold::Band;

/// What the relay was last seen to be doing.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Relay {
    /// Could not be read. Treated as "unknown", never as "off".
    Unknown,
    On,
    Off,
}

impl Relay {
    pub fn as_u8(self) -> u8 {
        match self {
            Relay::Unknown => 0,
            Relay::On => 1,
            Relay::Off => 2,
        }
    }

    pub fn from_u8(value: u8) -> Relay {
        match value {
            1 => Relay::On,
            2 => Relay::Off,
            _ => Relay::Unknown,
        }
    }
}

/// What the app should do with the plug now.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Action {
    None,
    TurnOn,
    TurnOff,
}

impl Action {
    pub fn as_u8(self) -> u8 {
        match self {
            Action::None => 0,
            Action::TurnOn => 1,
            Action::TurnOff => 2,
        }
    }

    pub fn from_u8(value: u8) -> Action {
        match value {
            1 => Action::TurnOn,
            2 => Action::TurnOff,
            _ => Action::None,
        }
    }

    /// Why, for the log. The user-facing text belongs to the platform.
    pub fn reason(self) -> &'static str {
        match self {
            Action::None => "No change.",
            Action::TurnOn => "Battery at or below the low level; turn the plug on.",
            Action::TurnOff => "Battery at or above the high level; turn the plug off.",
        }
    }
}

/// Why a plug configuration cannot be used.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum PlugConfigError {
    DeviceIdMissing,
    HostMissing,
    PortOutOfRange,
    ThresholdsOutOfRange,
    LowNotBelowHigh,
    GapTooSmall,
}

/// The parts of the plug configuration the decision depends on.
///
/// The device id, host and port are deliberately not here: they are needed to
/// reach the plug, not to decide what to tell it, and keeping them out means the
/// decision can be tested without a network.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct PlugConfig {
    pub enabled: bool,
    pub high: i32,
    pub low: i32,
}

impl PlugConfig {
    pub fn new(enabled: bool, high: i32, low: i32) -> Self {
        Self { enabled, high, low }
    }

    /// Validates the connection fields too, since the platform has them and the
    /// same rule applies on both.
    pub fn validate(
        &self,
        device_id_present: bool,
        host_present: bool,
        port: u16,
    ) -> Option<PlugConfigError> {
        if !device_id_present {
            return Some(PlugConfigError::DeviceIdMissing);
        }
        if !host_present {
            return Some(PlugConfigError::HostMissing);
        }
        if port == 0 {
            return Some(PlugConfigError::PortOutOfRange);
        }
        if self.low < 0 || self.high > 100 || self.high < 0 || self.low > 100 {
            return Some(PlugConfigError::ThresholdsOutOfRange);
        }
        if self.low >= self.high {
            return Some(PlugConfigError::LowNotBelowHigh);
        }
        if self.high - self.low < crate::threshold::MINIMUM_GAP {
            return Some(PlugConfigError::GapTooSmall);
        }
        None
    }
}

/// Decide what to do with the relay.
///
/// The relay state decides whether a command is *needed*, never whether one is
/// *allowed*. Requiring a successful read deadlocked the feature once: when the
/// plug did not answer, the app did nothing, so turning the charger back on had to
/// be done by hand. `Relay::Unknown` therefore still produces a command when the
/// band says one is due.
pub fn decide(band: Band, relay: Relay, enabled: bool) -> Action {
    if !enabled {
        return Action::None;
    }
    match band {
        Band::High => {
            if relay == Relay::Off {
                Action::None
            } else {
                Action::TurnOff
            }
        }
        Band::Low => {
            if relay == Relay::On {
                Action::None
            } else {
                Action::TurnOn
            }
        }
        _ => Action::None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_disabled_plug_never_acts() {
        assert_eq!(decide(Band::High, Relay::On, false), Action::None);
        assert_eq!(decide(Band::Low, Relay::Off, false), Action::None);
    }

    #[test]
    fn the_relay_decides_whether_a_command_is_needed() {
        assert_eq!(decide(Band::High, Relay::Off, true), Action::None);
        assert_eq!(decide(Band::Low, Relay::On, true), Action::None);
        assert_eq!(decide(Band::High, Relay::On, true), Action::TurnOff);
        assert_eq!(decide(Band::Low, Relay::Off, true), Action::TurnOn);
    }

    #[test]
    fn an_unreadable_relay_still_produces_a_command() {
        // Requiring a successful read deadlocked the feature: when the plug did
        // not answer, the app did nothing and the charger had to be unplugged by
        // hand.
        assert_eq!(decide(Band::High, Relay::Unknown, true), Action::TurnOff);
        assert_eq!(decide(Band::Low, Relay::Unknown, true), Action::TurnOn);
    }

    #[test]
    fn the_middle_band_does_nothing() {
        assert_eq!(decide(Band::InBand, Relay::On, true), Action::None);
        assert_eq!(decide(Band::Unknown, Relay::On, true), Action::None);
    }

    #[test]
    fn configuration_validation_covers_every_field() {
        let ok = PlugConfig::new(true, 95, 15);
        assert_eq!(ok.validate(true, true, 6668), None);

        assert_eq!(
            ok.validate(false, true, 6668),
            Some(PlugConfigError::DeviceIdMissing)
        );
        assert_eq!(
            ok.validate(true, false, 6668),
            Some(PlugConfigError::HostMissing)
        );
        assert_eq!(
            ok.validate(true, true, 0),
            Some(PlugConfigError::PortOutOfRange)
        );
        assert_eq!(
            PlugConfig::new(true, 95, 93).validate(true, true, 6668),
            Some(PlugConfigError::GapTooSmall)
        );
        assert_eq!(
            PlugConfig::new(true, 20, 90).validate(true, true, 6668),
            Some(PlugConfigError::LowNotBelowHigh)
        );
        assert_eq!(
            PlugConfig::new(true, 120, 20).validate(true, true, 6668),
            Some(PlugConfigError::ThresholdsOutOfRange)
        );
    }

    #[test]
    fn relay_and_action_round_trip_through_their_numbers() {
        for relay in [Relay::Unknown, Relay::On, Relay::Off] {
            assert_eq!(Relay::from_u8(relay.as_u8()), relay);
        }
        for action in [Action::None, Action::TurnOn, Action::TurnOff] {
            assert_eq!(Action::from_u8(action.as_u8()), action);
        }
    }
}
