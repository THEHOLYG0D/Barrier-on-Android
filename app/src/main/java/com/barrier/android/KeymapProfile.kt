package com.barrier.android

import org.json.JSONObject

sealed class GameControl(val keyCombo: String) {
    class Tap(keyCombo: String, val xPct: Double, val yPct: Double) : GameControl(keyCombo)
    class Swipe(
        keyCombo: String,
        val x1Pct: Double,
        val y1Pct: Double,
        val x2Pct: Double,
        val y2Pct: Double,
        val speed: Double
    ) : GameControl(keyCombo)
}

data class KeymapProfile(
    val schemeName: String,
    val controls: List<GameControl>
) {
    companion object {
        fun parseBlueStacksCfg(jsonStr: String): KeymapProfile? {
            return try {
                val root = JSONObject(jsonStr)
                val schemes = root.optJSONArray("ControlSchemes") ?: return null
                var chosen: JSONObject? = null
                for (i in 0 until schemes.length()) {
                    val s = schemes.getJSONObject(i)
                    if (s.optBoolean("Selected", false)) {
                        chosen = s
                        break
                    }
                    if (!s.optBoolean("BuiltIn", true)) {
                        chosen = s
                    }
                }
                if (chosen == null && schemes.length() > 0) {
                    chosen = schemes.getJSONObject(0)
                }
                chosen ?: return null

                val name = chosen.optString("Name", "Custom")
                val arr = chosen.optJSONArray("GameControls") ?: return KeymapProfile(name, emptyList())
                val list = mutableListOf<GameControl>()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val type = obj.optString("Type")
                    val key = obj.optString("Key").trim()
                    if (key.isEmpty()) continue
                    when (type) {
                        "Tap" -> {
                            list.add(
                                GameControl.Tap(
                                    keyCombo = key,
                                    xPct = obj.optDouble("X", 50.0),
                                    yPct = obj.optDouble("Y", 50.0)
                                )
                            )
                        }
                        "Swipe" -> {
                            list.add(
                                GameControl.Swipe(
                                    keyCombo = key,
                                    x1Pct = obj.optDouble("X1", 50.0),
                                    y1Pct = obj.optDouble("Y1", 50.0),
                                    x2Pct = obj.optDouble("X2", 50.0),
                                    y2Pct = obj.optDouble("Y2", 50.0),
                                    speed = obj.optDouble("Speed", 200.0)
                                )
                            )
                        }
                    }
                }
                KeymapProfile(name, list)
            } catch (_: Exception) {
                null
            }
        }

        fun matches(keyCombo: String, keyId: Int, mask: Int): Boolean {
            val parts = keyCombo.split("+").map { it.trim().lowercase() }
            val needsShift = parts.contains("shift")
            val needsCtrl = parts.contains("ctrl")
            val needsAlt = parts.contains("alt")

            val shiftHeld = (mask and 0x0001) != 0
            val ctrlHeld = (mask and 0x0002) != 0
            val altHeld = (mask and 0x0004) != 0

            val mainKey = parts.lastOrNull { it != "shift" && it != "ctrl" && it != "alt" }
            if (mainKey == null) {
                // Modifier-only binding like "Shift" or "Ctrl"
                return (needsShift && (keyId == 0xEFE1 || keyId == 0xEFE2)) ||
                    (needsCtrl && (keyId == 0xEFE3 || keyId == 0xEFE4)) ||
                    (needsAlt && (keyId == 0xEFE9 || keyId == 0xEFEA))
            }

            if (needsShift && !shiftHeld) return false
            if (needsCtrl && !ctrlHeld) return false
            if (needsAlt && !altHeld) return false

            return when (mainKey) {
                "left" -> keyId == 0xEF51
                "up" -> keyId == 0xEF52
                "right" -> keyId == 0xEF53
                "down" -> keyId == 0xEF54
                "enter", "return" -> keyId == 0xEF0D || keyId == '\r'.code || keyId == '\n'.code
                "tab" -> keyId == 0xEF09 || keyId == '\t'.code
                "space" -> keyId == ' '.code
                "oem3" -> keyId == '`'.code || keyId == '~'.code
                else -> mainKey.length == 1 && keyId == mainKey[0].code ||
                    (mainKey.length == 1 && keyId == mainKey[0].uppercaseChar().code)
            }
        }
    }
}
