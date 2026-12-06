using BatteryGuardian.Signals;
using Xunit;

namespace BatteryGuardian.Tests
{
    /// <summary>
    /// The gap the settings screen must enforce.
    /// </summary>
    /// <remarks>
    /// The engine refuses a pair closer than <see cref="ThresholdPair.MinimumGap"/>
    /// and reports Unknown, which turns alerting and plug control off without saying
    /// so. The settings window used to accept exactly that pair.
    /// </remarks>
    public class ThresholdGapTests
    {
        [Fact]
        public void TheDefaultPairIsUsable()
        {
            Assert.Null(new ThresholdPair(95, 15).ValidationError());
        }

        [Fact]
        public void APairExactlyAtTheMinimumGapIsUsable()
        {
            Assert.Equal(5, ThresholdPair.MinimumGap);
            Assert.Null(new ThresholdPair(95, 90).ValidationError());
        }

        [Fact]
        public void APairOneShortOfTheGapIsRefused()
        {
            Assert.NotNull(new ThresholdPair(94, 90).ValidationError());
        }

        [Fact]
        public void ThePairThatSilencedTheAppIsRefused()
        {
            // 95/93 saved cleanly and left the app alerting on nothing, forever.
            Assert.NotNull(new ThresholdPair(95, 93).ValidationError());
        }

        [Fact]
        public void AnInvertedOrEqualPairIsRefused()
        {
            Assert.NotNull(new ThresholdPair(20, 90).ValidationError());
            Assert.NotNull(new ThresholdPair(50, 50).ValidationError());
        }

        [Fact]
        public void ThresholdsOutsideZeroToHundredAreRefused()
        {
            Assert.NotNull(new ThresholdPair(120, 20).ValidationError());
            Assert.NotNull(new ThresholdPair(80, -5).ValidationError());
        }

        [Fact]
        public void TheMessageNamesTheGapSoTheUserCanFixIt()
        {
            var error = new ThresholdPair(80, 78).ValidationError();
            Assert.NotNull(error);
            Assert.Contains("5", error!);
        }
    }
}
