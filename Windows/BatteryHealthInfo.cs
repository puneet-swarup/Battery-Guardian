using System;
using BatteryGuardian.Core;

namespace BatteryGuardian
{
    /// <summary>
    /// Represents the health of a laptop battery, derived from its design capacity
    /// versus its current full-charge capacity.
    /// </summary>
    public class BatteryHealthInfo
    {
        /// <summary>Original design capacity in milliwatt-hours (mWh).</summary>
        public uint DesignCapacityMwh { get; set; }

        /// <summary>Current full-charge capacity in milliwatt-hours (mWh).</summary>
        public uint FullChargeCapacityMwh { get; set; }

        /// <summary>
        /// Health percentage (0-100). Returns -1 if it cannot be calculated.
        /// </summary>
        public int HealthPercent
        {
            get
            {
                return BatteryCore.HealthPercent(FullChargeCapacityMwh, DesignCapacityMwh) ?? -1;
            }
        }

        /// <summary>A human-readable description of the health status.</summary>
        public string HealthLabel
        {
            get
            {
                // The band is the core's; the wording is ours.
                return BatteryCore.HealthBand(FullChargeCapacityMwh, DesignCapacityMwh) switch
                {
                    3 => "Good",
                    2 => "Fair",
                    1 => "Poor",
                    _ => "Unavailable",
                };
            }
        }
    }
}