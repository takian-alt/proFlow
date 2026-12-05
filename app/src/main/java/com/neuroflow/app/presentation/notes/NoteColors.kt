package com.neuroflow.app.presentation.notes

import androidx.compose.ui.graphics.Color

data class NoteColorItem(
    val id: String,
    val name: String,
    val lightColor: Color,
    val darkColor: Color
)

object NoteColors {
    val items = listOf(
        NoteColorItem(
            id = "DEFAULT",
            name = "Default",
            lightColor = Color(0xFFF4F5F7),
            darkColor = Color(0xFF1A1D22)
        ),
        NoteColorItem(
            id = "BUTTER",
            name = "Butter",
            lightColor = Color(0xFFF5F0DF),
            darkColor = Color(0xFF292619)
        ),
        NoteColorItem(
            id = "PEACH",
            name = "Peach",
            lightColor = Color(0xFFF4E9DF),
            darkColor = Color(0xFF2C221A)
        ),
        NoteColorItem(
            id = "CORAL",
            name = "Coral",
            lightColor = Color(0xFFF4E4E4),
            darkColor = Color(0xFF2E1C1E)
        ),
        NoteColorItem(
            id = "MINT",
            name = "Mint",
            lightColor = Color(0xFFE6EFE8),
            darkColor = Color(0xFF18271E)
        ),
        NoteColorItem(
            id = "TEAL",
            name = "Teal",
            lightColor = Color(0xFFE3EEED),
            darkColor = Color(0xFF162626)
        ),
        NoteColorItem(
            id = "SKY",
            name = "Sky",
            lightColor = Color(0xFFE5ECF4),
            darkColor = Color(0xFF18222E)
        ),
        NoteColorItem(
            id = "LAVENDER",
            name = "Lavender",
            lightColor = Color(0xFFEDE8F4),
            darkColor = Color(0xFF231E2E)
        ),
        NoteColorItem(
            id = "ROSE",
            name = "Rose",
            lightColor = Color(0xFFF2E5EC),
            darkColor = Color(0xFF2C1B24)
        )
    )

    fun getColor(colorId: String?, isDark: Boolean): Color {
        val found = items.find { it.id.equals(colorId, ignoreCase = true) } ?: items.first()
        return if (isDark) found.darkColor else found.lightColor
    }
}
