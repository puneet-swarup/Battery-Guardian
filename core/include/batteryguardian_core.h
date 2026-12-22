/*
 * Battery Guardian core - the C ABI.
 *
 * Hand-written to match `src/ffi.rs`, which is the source of truth. If the two
 * disagree, the Rust is right and this file is a bug.
 *
 * Every function is total: bad input yields a zeroed or "unknown" result. None of
 * them can panic, and the library is built with `panic = "abort"`, so a panic would
 * terminate the caller's process rather than unwind across the boundary.
 *
 * Bands:   0 unknown, 1 low, 2 in band, 3 high
 * Actions: 0 none,    1 turn on, 2 turn off
 * Relays:  0 unknown, 1 on, 2 off
 *
 * Handles. A value that cannot cross by value - the analysis result - is referred to
 * by a handle. A handle is a registry index, not an address: a stale, freed, forged
 * or wrong-type handle reads as "absent" and the call does nothing. Handles must be
 * released with bg_stats_free; releasing twice is a no-op.
 */

#ifndef BATTERYGUARDIAN_CORE_H
#define BATTERYGUARDIAN_CORE_H

#include <stdint.h>
#include <stddef.h>

#ifdef __cplusplus
extern "C" {
#endif

/* The largest number of readings a single analysis will accept. */
#define BG_MAX_READINGS 1000000u

typedef struct {
    uint8_t band;      /* 0 unknown, 1 low, 2 in band, 3 high */
    uint8_t previous;
    uint8_t changed;   /* 1 when the band changed on this reading */
} BgSignal;

typedef struct {
    int64_t utc_millis;  /* milliseconds since the Unix epoch, UTC */
    int32_t percent;
    uint8_t on_ac;       /* 1 when the charger was plugged in */
} BgReading;

/* Field selectors for bg_stats_get_int. */
#define BG_FIELD_TOTAL              0
#define BG_FIELD_AVERAGE            1
#define BG_FIELD_MIN                2
#define BG_FIELD_MAX                3
#define BG_FIELD_ABOVE_SECS         4
#define BG_FIELD_BELOW_SECS         5
#define BG_FIELD_IDEAL_SECS         6
#define BG_FIELD_DAYS               7
#define BG_FIELD_HAS_DRAIN          8
#define BG_FIELD_HAS_TIME_TO_EMPTY  9
#define BG_FIELD_TIME_TO_EMPTY_SECS 10
#define BG_FIELD_DAILY_COUNT        13

/* Field selectors for bg_stats_get_double. */
#define BG_FIELD_DRAIN_PER_HOUR 11
#define BG_FIELD_ANNUAL_WEAR    12

/* Field selectors for bg_daily_get_int. */
#define BG_DAY_INDEX   0
#define BG_DAY_AVERAGE 1
#define BG_DAY_MIN     2
#define BG_DAY_MAX     3
#define BG_DAY_COUNT   4

/* Threshold validation: 0 usable, 1 out of range, 2 low not below high,
 * 3 gap too small, 4 negative margin. */
uint8_t bg_validate_thresholds(int32_t high, int32_t low, int32_t margin);

/* Classify one reading. has_pair = 0 means "no pair configured". */
BgSignal bg_evaluate_threshold(int32_t battery_percent,
                               uint8_t reading_usable,
                               uint8_t has_pair,
                               int32_t high,
                               int32_t low,
                               int32_t margin,
                               uint8_t previous);

/* Which alerts apply: bit 0 high, bit 1 low. */
uint8_t bg_evaluate_alert(uint8_t band, uint8_t on_ac);

/* 1 when the minute falls inside the quiet window. */
uint8_t bg_is_quiet_at(uint8_t enabled, uint16_t start_minute,
                       uint16_t end_minute, uint16_t minute);

/* Quiet-hours validation: 0 usable, 1 times outside a day, 2 start and end equal. */
uint8_t bg_validate_quiet_hours(uint8_t enabled, uint16_t start_minute,
                                uint16_t end_minute);

/* 0 none, 1 turn on, 2 turn off. */
uint8_t bg_decide_plug(uint8_t band, uint8_t relay, uint8_t enabled);

/* Plug configuration: 0 usable, 1 device id missing, 2 host missing,
 * 3 port out of range, 4 thresholds out of range, 5 low not below high,
 * 6 gap too small. */
uint8_t bg_validate_plug(uint8_t enabled, int32_t high, int32_t low,
                         uint8_t device_id_present, uint8_t host_present,
                         uint16_t port);

/* Analyse readings and return a handle. Null readings or a zero count analyse as
 * no data. The handle must be released with bg_stats_free. */
uint64_t bg_analyze_alloc(const BgReading *readings, size_t count,
                          int32_t high_zone, int32_t low_zone);

/* Release a handle. Releasing twice, or releasing a handle never issued, does
 * nothing. */
void bg_stats_free(uint64_t handle);

/* Read one field of the statistics. An absent handle or unknown field reads 0. */
int64_t bg_stats_get_int(uint64_t handle, uint8_t field);
double  bg_stats_get_double(uint64_t handle, uint8_t field);

/* Read one field of one daily row. Out-of-range indexes and handles read 0. */
int64_t bg_daily_get_int(uint64_t handle, size_t index, uint8_t field);

/* Major << 16 | minor << 8 | patch, as of this build. */
uint32_t bg_version(void);

/* Round-trip an action code, for bindings that keep their own enums. */
uint8_t bg_action_of(uint8_t action);

#ifdef __cplusplus
}
#endif

#endif /* BATTERYGUARDIAN_CORE_H */
