/*
 * Battery Guardian core - the C ABI.
 *
 * Hand-written to match `src/ffi.rs`. Every function is total: bad input yields a
 * zeroed or "unknown" result, never a panic, because a panic across this boundary
 * is undefined behaviour in the caller's process.
 *
 * Bands:   0 unknown, 1 low, 2 in band, 3 high
 * Actions: 0 none,    1 turn on, 2 turn off
 * Relays:  0 unknown, 1 on, 2 off
 */

#ifndef BATTERYGUARDIAN_CORE_H
#define BATTERYGUARDIAN_CORE_H

#include <stdint.h>
#include <stddef.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct {
    uint8_t band;      /* 0 unknown, 1 low, 2 in band, 3 high */
    uint8_t previous;
    uint8_t changed;   /* 1 when the band changed on this reading */
} BgSignal;

typedef struct {
    int64_t utc_secs;
    int32_t percent;
    uint8_t on_ac;     /* 1 when the charger was plugged in */
} BgReading;

typedef struct {
    uint32_t total;
    int32_t  average;
    int32_t  min;
    int32_t  max;
    int64_t  above_secs;
    int64_t  below_secs;
    int64_t  ideal_secs;
    int32_t  days;
    uint8_t  has_drain;           /* 0 when the rate is unknown */
    double   drain_per_hour;
    uint8_t  has_time_to_empty;   /* 0 when unknown */
    int64_t  time_to_empty_secs;
    double   annual_wear;
} BgStats;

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

/* 0 none, 1 turn on, 2 turn off. */
uint8_t bg_decide_plug(uint8_t band, uint8_t relay, uint8_t enabled);

/* Analyse readings. A null pointer or a zero count yields zeroed statistics. */
BgStats bg_analyze(const BgReading *readings, size_t count,
                   int32_t high_zone, int32_t low_zone);

/* Plug configuration: 0 usable, 1 device id missing, 2 host missing,
 * 3 port out of range, 4 thresholds out of range, 5 low not below high,
 * 6 gap too small. */
uint8_t bg_validate_plug(uint8_t enabled, int32_t high, int32_t low,
                         uint8_t device_id_present, uint8_t host_present,
                         uint16_t port);

/* Major << 16 | minor << 8 | patch, as of this build. */
uint32_t bg_version(void);

/* Identity helpers, for bindings that keep their own enums. */
uint8_t bg_band_of(uint8_t band);
uint8_t bg_action_of(uint8_t action);

#ifdef __cplusplus
}
#endif

#endif /* BATTERYGUARDIAN_CORE_H */
