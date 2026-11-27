package it.tuoprogetto.copione.tts

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File

/**
 * Dove sta il file di configurazione sul telefono. Va in una cartella che Android NON include nei
 * backup su Google (noBackupFilesDir): le chiavi non lasciano il telefono.
 */
class TtsConfigStore(private val dir: File) {

    sealed class Loaded {
        object Missing : Loaded()
        class Ok(val config: TtsConfig) : Loaded()
        class Invalid(val message: String) : Loaded()
    }

    private val file = File(dir, FILE_NAME)

    fun load(): Loaded {
        if (!file.isFile) return Loaded.Missing
        return try {
            Loaded.Ok(TtsConfigParser.parse(file.readText(Charsets.UTF_8)))
        } catch (e: ConfigException) {
            Loaded.Invalid(e.message ?: "File di configurazione non valido.")
        } catch (e: java.io.IOException) {
            Loaded.Invalid("Non riesco a leggere il file di configurazione.")
        }
    }

    /** Controlla il testo e, solo se è valido, sostituisce il file attuale. Lancia ConfigException se non va. */
    fun save(text: String): TtsConfig {
        if (text.length > MAX_CHARS) throw ConfigException("Il file è troppo grande per essere una configurazione.")
        val config = TtsConfigParser.parse(text.removePrefix("﻿"))
        dir.mkdirs()
        val tmp = File(dir, "$FILE_NAME.tmp")
        tmp.writeText(text.removePrefix("﻿"), Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) throw ConfigException("Non riesco a salvare il file di configurazione.")
        }
        return config
    }

    fun clear() { file.delete() }

    companion object {
        const val FILE_NAME = "tts-config.json"
        const val MAX_CHARS = 100_000
    }
}

/** L'elenco delle voci scaricato dal servizio, tenuto sul telefono per non richiederlo a ogni avvio. */
class VoiceCatalog(private val dir: File) {

    private fun fileFor(id: ProviderId) = File(dir, "voices-${id.key}.json")

    fun read(id: ProviderId): List<CloudVoice>? {
        val f = fileFor(id)
        if (!f.isFile) return null
        return try {
            JsonParser.parseString(f.readText(Charsets.UTF_8)).asJsonArray.map {
                val o = it.asJsonObject
                CloudVoice(
                    o.get("id").asString,
                    o.get("label").asString,
                    VoiceGender.values().firstOrNull { g -> g.name == o.get("gender").asString } ?: VoiceGender.UNKNOWN
                )
            }
        } catch (e: Exception) {
            null
        }
    }

    fun write(id: ProviderId, voices: List<CloudVoice>) {
        dir.mkdirs()
        val arr = JsonArray()
        voices.forEach {
            arr.add(JsonObject().apply {
                addProperty("id", it.id); addProperty("label", it.label); addProperty("gender", it.gender.name)
            })
        }
        fileFor(id).writeText(arr.toString(), Charsets.UTF_8)
    }

    fun clear() { ProviderId.values().forEach { fileFor(it).delete() } }
}
