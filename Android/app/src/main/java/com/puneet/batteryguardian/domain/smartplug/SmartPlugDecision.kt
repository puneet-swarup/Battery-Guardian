package com.puneet.batteryguardian.domain.smartplug

import com.puneet.batteryguardian.core.BatteryCore
import com.puneet.batteryguardian.data.tuya.RelayState
import com.puneet.batteryguardian.domain.signals.BatteryBand
import com.puneet.batteryguardian.domain.signals.toCore

data class SmartPlugConfig(
 val enabled: Boolean = false,
 val highThreshold: Int = 95,
 val lowThreshold: Int = 15,
 val deviceId: String = "",
 val host: String = "",
 val port: Int = 6668,
 val relayDp: Int = 1,
 val protocolVersion: String = "3.5"
) {
 fun validationError(): String? =
  when (BatteryCore.validatePlug(
   enabled = enabled,
   high = highThreshold,
   low = lowThreshold,
   deviceIdPresent = deviceId.isNotBlank(),
   hostPresent = host.isNotBlank(),
   port = port,
  )) {
   1 -> "Device ID is required."
   2 -> "Device IP address is required."
   3 -> "Port must be 1-65535."
   4 -> "Thresholds must be 0-100."
   5 -> "Low threshold must be below high threshold."
   6 -> "Thresholds must be at least $MINIMUM_GAP_PERCENT points apart."
   else -> null
  }

 companion object {
  /**
   * How far apart the two levels must be. A relay that switches on a
   * one-point change chatters as the battery moves, which wears the
   * contacts and cycles the charger.
   */
  const val MINIMUM_GAP_PERCENT = 5
 }
}

private fun RelayState.toCore(): Int = when (this) {
 RelayState.ON -> BatteryCore.RELAY_ON
 RelayState.OFF -> BatteryCore.RELAY_OFF
 else -> BatteryCore.RELAY_UNKNOWN
}

object SmartPlugDecision {
 enum class Action { NONE, TURN_ON, TURN_OFF }
 data class Decision(val action: Action, val reason: String)

 /**
  * Decides what to do with the relay, given where the reading sits.
  *
  * Level-based, not edge-based, on purpose: the plug must end up correct even if
  * the app missed the moment a level was crossed - while it was starting, or
  * asleep. An alert wants the edge; a switch wants the level.
  */
 fun evaluate(band: BatteryBand, relay: RelayState, config: SmartPlugConfig): Decision {
 // Which action is due is the core's rule, shared with Windows. The reason string
 // stays here because it goes to the log and to the user.
 val action = BatteryCore.decidePlug(band.toCore(), relay.toCore(), config.enabled)
 return when (action) {
  BatteryCore.ACTION_TURN_OFF ->
   if (relay == RelayState.OFF) Decision(Action.NONE, "Battery >= high; plug already OFF.")
   else Decision(Action.TURN_OFF, "Battery >= high; turn OFF.")
  BatteryCore.ACTION_TURN_ON ->
   if (relay == RelayState.ON) Decision(Action.NONE, "Battery <= low; plug already ON.")
   else Decision(Action.TURN_ON, "Battery <= low; turn ON.")
  else ->
   if (!config.enabled) Decision(Action.NONE, "Disabled.")
   else if (band == BatteryBand.UNKNOWN) Decision(Action.NONE, "Battery unknown.")
   else Decision(Action.NONE, "Within thresholds.")
 }
 return Decision(Action.NONE, "Within thresholds.")
 }
}
