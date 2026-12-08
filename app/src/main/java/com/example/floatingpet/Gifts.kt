package com.example.floatingpet

import android.content.Context
import java.security.MessageDigest

/**
 * Kode Gift: kode rahasia yang membuka karakter 3D spesial.
 *
 * Repo ini publik, jadi kodenya TIDAK ditulis di sini. Yang disimpan hanya sidik jari
 * SHA-256 dari kode yang sudah dinormalkan (huruf kecil, tanpa spasi).
 * Menambah gift baru: hitung sha256 kode barunya, lalu tambahkan satu baris di [ALL].
 */
object Gifts {
    const val KEY_UNLOCKED = "gifts_unlocked"

    data class Gift(
        val id: String,
        val hash: String,
        val animals: List<String>,
        val title: String,
        val letter: String
    )

    val ALL = listOf(
        Gift(
            id = "maruko_nabila",
            hash = "89285c9fe0355c2969afbc761c341ace9817d1e4ba5f6a356c69767ff1f48469",
            animals = listOf("maruko"),
            title = "Maruko-chan",
            letter = "Maruko hadir sebagai teman baru! 🌸"
        ),
        Gift(
            id = "love1",
            hash = "8d7af2b2a1412c64471afed13c42ac21bf735544b19acca93181870193be635d",
            animals = listOf("nabila", "nala"),
            title = "Karakter Cinta",
            letter = "Terima kasih sudah selalu ada 💗"
        )
    )

    fun normalize(code: String) = code.lowercase().filterNot { it.isWhitespace() }

    private fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(FloatingPetService.PREFS_NAME, Context.MODE_PRIVATE)

    fun unlockedIds(ctx: Context): Set<String> = prefs(ctx).getStringSet(KEY_UNLOCKED, emptySet()) ?: emptySet()

    fun unlockedGifts(ctx: Context): List<Gift> = unlockedIds(ctx).let { ids -> ALL.filter { it.id in ids } }

    /** Karakter rahasia yang sudah terbuka (otomatis muncul di halaman Pilih 3D). */
    fun unlockedAnimals(ctx: Context): Set<String> = unlockedGifts(ctx).flatMap { it.animals }.toSet()

    sealed class Result {
        class Opened(val gift: Gift) : Result()
        class Already(val gift: Gift) : Result()
        object Wrong : Result()
    }

    fun redeem(ctx: Context, code: String): Result {
        val h = sha256(normalize(code))
        val gift = ALL.firstOrNull { it.hash == h } ?: return Result.Wrong
        val ids = unlockedIds(ctx)
        if (gift.id in ids) return Result.Already(gift)
        prefs(ctx).edit().putStringSet(KEY_UNLOCKED, ids + gift.id).apply()
        return Result.Opened(gift)
    }
}
