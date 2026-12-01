package com.idzam.layarai

import android.content.Context

/** Penampilan Vulpi: warna bulu dan aksesoris. Dibaca langsung oleh semua tampilan Vulpi (Home dan yang melayang). */
object Outfit {
    const val NONE = "none"
    val HEAD = listOf(NONE, "partyhat", "crown", "bow")
    val FACE = listOf(NONE, "glasses", "shades")
    val NECK = listOf(NONE, "scarf", "bowtie", "bell")
    val FUR = listOf("jingga", "salju", "perak", "cokelat")

    @Volatile var head: String = NONE
    @Volatile var face: String = NONE
    @Volatile var neck: String = NONE
    @Volatile var fur: String = "jingga"

    class Palette(val fur: Int, val earIn: Int, val cream: Int)

    private val palettes = mapOf(
        "jingga" to Palette(Glass.c(0xFFF09A4E), Glass.c(0xFF8A4B2A), Glass.c(0xFFFFF1DC)),
        "salju" to Palette(Glass.c(0xFFE9EEF5), Glass.c(0xFFC79DAA), Glass.c(0xFFFFFFFF)),
        "perak" to Palette(Glass.c(0xFFB4BDC9), Glass.c(0xFF6B7280), Glass.c(0xFFF3F4F6)),
        "cokelat" to Palette(Glass.c(0xFF9A6A47), Glass.c(0xFF5A3A26), Glass.c(0xFFF2E3D0))
    )

    fun palette(id: String): Palette = palettes[id] ?: palettes.getValue("jingga")

    private fun pick(v: String, list: List<String>, def: String): String = if (list.contains(v)) v else def

    fun load(c: Context) {
        head = pick(Prefs.outfit(c, "head"), HEAD, NONE)
        face = pick(Prefs.outfit(c, "face"), FACE, NONE)
        neck = pick(Prefs.outfit(c, "neck"), NECK, NONE)
        fur = pick(Prefs.outfit(c, "fur"), FUR, "jingga")
    }

    fun label(id: String): String = when (id) {
        NONE -> "Tanpa"
        "partyhat" -> "Topi pesta"
        "crown" -> "Mahkota"
        "bow" -> "Pita"
        "glasses" -> "Kacamata"
        "shades" -> "Kacamata hitam"
        "scarf" -> "Syal"
        "bowtie" -> "Dasi kupu"
        "bell" -> "Lonceng"
        "jingga" -> "Jingga"
        "salju" -> "Salju"
        "perak" -> "Perak"
        "cokelat" -> "Cokelat"
        else -> id
    }
}
