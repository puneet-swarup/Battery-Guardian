namespace BatteryGuardian.SmartPlug
{
    /// <summary>
    /// The rule behind "switch the plug off when the machine goes away".
    /// </summary>
    /// <remarks>
    /// There used to be a second half: the relay state was recorded on the way out
    /// and put back on return. It was removed because it answers a different
    /// question. A laptop that sleeps at 80% with the plug on may reach 95% while
    /// asleep - but the machine is asleep, so nothing switches the charger off.
    /// Restoring "on" afterwards reinstates a decision the battery has since
    /// invalidated.
    ///
    /// Every evaluation already reads the live relay state and the live charge, so
    /// the honest model is: cut on the way out, then let the rules decide on
    /// return. No memory, no stale intent.
    /// </remarks>
    public static class SmartPlugSleepPolicy
    {
        /// <summary>Whether a sleep, hibernate, shutdown or lid close should cut the plug.</summary>
        public static bool ShouldSwitchOff(bool plugEnabled, bool switchOffWhenSleeping)
            => plugEnabled && switchOffWhenSleeping;
    }
}
