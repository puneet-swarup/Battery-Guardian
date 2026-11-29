using System.Linq;
using BatteryGuardian.SmartPlug;
using Xunit;

namespace BatteryGuardian.Tests
{
    /// <summary>
    /// The sleep path is one decision now: cut the plug or leave it alone.
    /// </summary>
    /// <remarks>
    /// There used to be a second half - remembering the relay state and putting it
    /// back on return - and these tests used to cover it. It was removed: a laptop
    /// asleep at 80% with the plug on can pass 95% while asleep, and restoring
    /// "on" afterwards reinstates a decision the battery has already invalidated.
    /// The evaluation after wake reads the live state and decides, so there is
    /// nothing to remember and nothing to restore.
    /// </remarks>
    public class SmartPlugSleepPolicyTests
    {
        [Theory]
        [InlineData(true, true, true)]
        [InlineData(true, false, false)]
        [InlineData(false, true, false)]
        [InlineData(false, false, false)]
        public void ThePlugIsCutOnlyWhenBothSettingsAllowIt(
            bool plugEnabled, bool switchOffWhenSleeping, bool expected)
        {
            Assert.Equal(expected, SmartPlugSleepPolicy.ShouldSwitchOff(plugEnabled, switchOffWhenSleeping));
        }

        [Fact]
        public void ThePolicyNoLongerRemembersAnything()
        {
            // Guards the removal itself: if somebody reintroduces a Remember or a
            // StateToRestore, this fails and the decision has to be argued again.
            var members = typeof(SmartPlugSleepPolicy)
                .GetMethods()
                .Select(m => m.Name)
                .ToList();

            Assert.DoesNotContain("Remember", members);
            Assert.DoesNotContain("StateToRestore", members);
        }
    }
}
