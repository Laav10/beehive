package dev.beehive

import android.content.SharedPreferences
import java.util.Locale
import java.util.UUID

/** Local enrolled references and explicit per-file feedback. */
object FaceProfiles {
    fun referenceVersion(prefs: SharedPreferences): Int = prefs.getInt("reference_version", 0)

    private fun bumpVersion(prefs: SharedPreferences) {
        prefs.edit().putInt("reference_version", referenceVersion(prefs) + 1).commit()
    }

    private fun encoded(person: String, embedding: FloatArray) =
        "${person.trim()}\t${embedding.joinToString(",")}"

    fun references(prefs: SharedPreferences): List<FaceReference> = prefs.all.mapNotNull { (key, value) ->
        if (!key.startsWith("person:") && !key.startsWith("learned:")) return@mapNotNull null
        val raw = value as? String ?: return@mapNotNull null
        val person = raw.substringBefore('\t').trim()
        val embedding = runCatching {
            raw.substringAfter('\t').split(',').map(String::toFloat).toFloatArray()
        }.getOrNull()
        if (person.isBlank() || embedding == null || embedding.isEmpty()) null
        else FaceReference(person, embedding)
    }

    fun addManual(prefs: SharedPreferences, person: String, embedding: FloatArray) {
        prefs.edit().putString("person:${UUID.randomUUID()}", encoded(person, embedding)).commit()
        bumpVersion(prefs)
    }

    private fun learnedKey(item: ItemRow, person: String) =
        "learned:${item.id}:${person.trim().lowercase(Locale.ROOT)}"

    fun learnSingleFace(prefs: SharedPreferences, item: ItemRow, person: String,
                        embedding: FloatArray): Boolean {
        val key = learnedKey(item, person)
        val learnedCount = prefs.all.keys.count { it.startsWith("learned:") &&
            it.endsWith(":${person.trim().lowercase(Locale.ROOT)}") }
        if (key !in prefs.all && learnedCount >= 12) return false
        prefs.edit().putString(key, encoded(person, embedding)).commit()
        bumpVersion(prefs)
        return true
    }

    private fun decisionKey(item: ItemRow, person: String) =
        "decision:${item.id}:${person.trim().lowercase(Locale.ROOT)}"

    private fun stamp(item: ItemRow) = "${item.size}:${item.modified}"

    fun decision(prefs: SharedPreferences, item: ItemRow, person: String): String? {
        val raw = prefs.getString(decisionKey(item, person), null) ?: return null
        return raw.substringAfter('\t').takeIf { raw.substringBefore('\t') == stamp(item) }
    }

    fun decisions(prefs: SharedPreferences, item: ItemRow, people: Collection<String>): Map<String, String> =
        people.mapNotNull { person -> decision(prefs, item, person)?.let { person to it } }.toMap()

    fun setDecision(prefs: SharedPreferences, item: ItemRow, person: String, choice: String?) {
        val editor = prefs.edit()
        val key = decisionKey(item, person)
        if (choice == null) editor.remove(key)
        else editor.putString(key, "${stamp(item)}\t$choice")
        val removedLearned = choice != "confirm" && prefs.contains(learnedKey(item, person))
        if (removedLearned) editor.remove(learnedKey(item, person))
        editor.commit()
        if (removedLearned) bumpVersion(prefs)
    }
}
