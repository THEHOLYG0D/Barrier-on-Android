package com.barrier.android

/**
 * Maps Barrier/Synergy KeyIDs (X11-derived) to Linux input-event-codes.h keycodes.
 */
object KeyMap {
    private val map = mapOf(
        // Letters (ASCII)
        'a'.code to 30, 'A'.code to 30,
        'b'.code to 48, 'B'.code to 48,
        'c'.code to 46, 'C'.code to 46,
        'd'.code to 32, 'D'.code to 32,
        'e'.code to 18, 'E'.code to 18,
        'f'.code to 33, 'F'.code to 33,
        'g'.code to 34, 'G'.code to 34,
        'h'.code to 35, 'H'.code to 35,
        'i'.code to 23, 'I'.code to 23,
        'j'.code to 36, 'J'.code to 36,
        'k'.code to 37, 'K'.code to 37,
        'l'.code to 38, 'L'.code to 38,
        'm'.code to 50, 'M'.code to 50,
        'n'.code to 49, 'N'.code to 49,
        'o'.code to 24, 'O'.code to 24,
        'p'.code to 25, 'P'.code to 25,
        'q'.code to 16, 'Q'.code to 16,
        'r'.code to 19, 'R'.code to 19,
        's'.code to 31, 'S'.code to 31,
        't'.code to 20, 'T'.code to 20,
        'u'.code to 22, 'U'.code to 22,
        'v'.code to 47, 'V'.code to 47,
        'w'.code to 17, 'W'.code to 17,
        'x'.code to 45, 'X'.code to 45,
        'y'.code to 21, 'Y'.code to 21,
        'z'.code to 44, 'Z'.code to 44,

        // Numbers & Symbols
        '1'.code to 2, '!'.code to 2,
        '2'.code to 3, '@'.code to 3,
        '3'.code to 4, '#'.code to 4,
        '4'.code to 5, '$'.code to 5,
        '5'.code to 6, '%'.code to 6,
        '6'.code to 7, '^'.code to 7,
        '7'.code to 8, '&'.code to 8,
        '8'.code to 9, '*'.code to 9,
        '9'.code to 10, '('.code to 10,
        '0'.code to 11, ')'.code to 11,
        '-'.code to 12, '_'.code to 12,
        '='.code to 13, '+'.code to 13,
        '['.code to 26, '{'.code to 26,
        ']'.code to 27, '}'.code to 27,
        '\\'.code to 43, '|'.code to 43,
        ';'.code to 39, ':'.code to 39,
        '\''.code to 40, '"'.code to 40,
        '`'.code to 41, '~'.code to 41,
        ','.code to 51, '<'.code to 51,
        '.'.code to 52, '>'.code to 52,
        '/'.code to 53, '?'.code to 53,
        ' '.code to 57,

        // Special Keys (Barrier 0xEFxx)
        0xEF08 to 14,  // Backspace
        0xEF09 to 15,  // Tab
        0xEF0D to 28,  // Return / Enter
        0xEF1B to 1,   // Escape
        0xEFFF to 111, // Delete
        0xEF50 to 102, // Home
        0xEF51 to 105, // Left
        0xEF52 to 103, // Up
        0xEF53 to 106, // Right
        0xEF54 to 108, // Down
        0xEF55 to 104, // Page Up
        0xEF56 to 109, // Page Down
        0xEF57 to 107, // End
        0xEF63 to 110, // Insert

        // Modifiers (Barrier 0xEFEx)
        0xEFE1 to 42,  // Shift_L
        0xEFE2 to 54,  // Shift_R
        0xEFE3 to 29,  // Control_L
        0xEFE4 to 97,  // Control_R
        0xEFE5 to 58,  // Caps_Lock
        0xEFE7 to 125, // Meta_L
        0xEFE8 to 126, // Meta_R
        0xEFE9 to 56,  // Alt_L
        0xEFEA to 100, // Alt_R
        0xEFEB to 125, // Super_L
        0xEFEC to 126, // Super_R

        // Function Keys
        0xEFBE to 59,  // F1
        0xEFBF to 60,  // F2
        0xEFC0 to 61,  // F3
        0xEFC1 to 62,  // F4
        0xEFC2 to 63,  // F5
        0xEFC3 to 64,  // F6
        0xEFC4 to 65,  // F7
        0xEFC5 to 66,  // F8
        0xEFC6 to 67,  // F9
        0xEFC7 to 68,  // F10
        0xEFC8 to 87,  // F11
        0xEFC9 to 88,  // F12

        // Numpad (NumLock ON & OFF)
        0xEF7F to 69,  // Num_Lock
        0xEF8D to 96,  // KP_Enter
        0xEF95 to 71,  // KP_Home (7)
        0xEF96 to 75,  // KP_Left (4)
        0xEF97 to 72,  // KP_Up (8)
        0xEF98 to 77,  // KP_Right (6)
        0xEF99 to 80,  // KP_Down (2)
        0xEF9A to 73,  // KP_Page_Up (9)
        0xEF9B to 81,  // KP_Page_Down (3)
        0xEF9C to 79,  // KP_End (1)
        0xEF9D to 76,  // KP_Begin (5)
        0xEF9E to 82,  // KP_Insert (0)
        0xEF9F to 83,  // KP_Delete (.)
        0xEFAA to 55,  // KP_Multiply (*)
        0xEFAB to 78,  // KP_Add (+)
        0xEFAD to 74,  // KP_Subtract (-)
        0xEFAE to 83,  // KP_Decimal (.)
        0xEFAF to 98,  // KP_Divide (/)
        0xEFB0 to 82,  // KP_0
        0xEFB1 to 79,  // KP_1
        0xEFB2 to 80,  // KP_2
        0xEFB3 to 81,  // KP_3
        0xEFB4 to 75,  // KP_4
        0xEFB5 to 76,  // KP_5
        0xEFB6 to 77,  // KP_6
        0xEFB7 to 71,  // KP_7
        0xEFB8 to 72,  // KP_8
        0xEFB9 to 73,  // KP_9

        // System & Media / Android Shortcuts
        0xEF14 to 70,  // Scroll_Lock
        0xEF13 to 119, // Pause
        0xEF61 to 99,  // Print / SysRq
        0xEF67 to 139, // Menu
        0xE001 to 113, // AudioMute
        0xE002 to 114, // AudioDown
        0xE003 to 115, // AudioUp
        0xE004 to 164, // AudioPlay
        0xE005 to 166, // AudioStop
        0xE006 to 165, // AudioPrev
        0xE007 to 163, // AudioNext
        0xE008 to 158, // AppBack
        0xE00A to 172  // AppHome
    )

    fun barrierToLinuxKey(keyId: Int, @Suppress("UNUSED_PARAMETER") button: Int): Int {
        return map[keyId] ?: 0
    }
}
