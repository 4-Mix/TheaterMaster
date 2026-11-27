package it.tuoprogetto.copione.tts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class EngineTest {
    private val dirs = mutableListOf<File>()
    private fun dir() = tempDir().also { dirs += it }
    @After fun cleanup() { dirs.forEach { it.deleteRecursively() } }

    // ---------------- cache

    @Test
    fun cache_salvaERilegge() {
        val c = AudioCache(dir(), 1_000_000)
        val k = c.key(listOf("a", "b"))
        assertNull(c.get(k))
        c.put(k, byteArrayOf(1, 2, 3))
        assertEquals(listOf<Byte>(1, 2, 3), c.get(k)!!.readBytes().toList())
        assertTrue(c.contains(k))
        assertEquals(3L, c.sizeBytes())
        assertEquals(k, c.key(listOf("a", "b")))
        assertTrue(k != c.key(listOf("ab", "")))        // i separatori contano
        c.remove(k); assertFalse(c.contains(k))
    }

    @Test
    fun cache_cancellaIMenoUsati() {
        var t = 1000L
        val c = AudioCache(dir(), 25) { t }
        val ka = "a"; val kb = "b"; val kc = "c"
        t = 1000; c.put(ka, ByteArray(10))
        t = 2000; c.put(kb, ByteArray(10))
        t = 3000; c.get(ka)                               // a è stato usato di recente
        t = 4000; c.put(kc, ByteArray(10))                // 30 > 25: via il meno recente (b)
        assertTrue(c.contains(ka)); assertFalse(c.contains(kb)); assertTrue(c.contains(kc))
        assertTrue(c.sizeBytes() <= 25)
        c.clear(); assertEquals(0, c.count())
    }

    // ---------------- spezzare i testi

    @Test
    fun splitter() {
        assertEquals(listOf("Ciao."), TextSplitter.split("  Ciao. ", 100))
        val long = "Prima frase qui. Seconda frase qui! Terza frase qui?"
        val parts = TextSplitter.split(long, 25)
        assertTrue(parts.all { it.length <= 25 })
        assertEquals(long.replace(" ", ""), parts.joinToString("").replace(" ", ""))
        val noPunct = "parola ".repeat(20).trim()
        val p2 = TextSplitter.split(noPunct, 30)
        assertTrue(p2.all { it.length <= 30 })
        assertEquals(noPunct.replace(" ", ""), p2.joinToString("").replace(" ", ""))
    }

    // ---------------- sintetizzatore

    private fun synth(p: FakeProvider, cache: AudioCache = AudioCache(dir(), 10_000_000), speed: Double = 1.0) =
        CloudSynthesizer(p, cache, speed, Dispatchers.IO, retryDelayMs = 5)

    @Test
    fun sintetizzatore_laSecondaVoltaUsaLaCache() = runBlocking {
        val p = FakeProvider(); val s = synth(p)
        val f1 = s.fetch("Ciao a tutti.", "v1")
        val f2 = s.fetch("  Ciao a tutti.  ", "v1")     // spazi attorno: stessa frase
        assertEquals(f1, f2)
        assertEquals(1, p.calls.size)
        assertTrue(s.isCached("Ciao a tutti.", "v1"))
        assertFalse(s.isCached("Ciao a tutti.", "v2"))   // altra voce = altro audio
        s.fetch("Ciao a tutti.", "v2")
        assertEquals(2, p.calls.size)
    }

    @Test
    fun sintetizzatore_velocitaDiversaAltraCache() = runBlocking {
        val cache = AudioCache(dir(), 10_000_000)
        val p = FakeProvider()
        synth(p, cache, 1.0).fetch("x", "v")
        synth(p, cache, 1.2).fetch("x", "v")
        assertEquals(2, p.calls.size)
    }

    @Test
    fun sintetizzatore_richiesteInsiemeUnaSolaChiamata() = runBlocking {
        val p = FakeProvider(behaviour = { Thread.sleep(150); byteArrayOf(7) })
        val s = synth(p)
        val results = (1..6).map { async(Dispatchers.Default) { s.fetch("stessa frase", "v") } }.awaitAll()
        assertEquals(1, p.calls.size)
        assertEquals(1, results.toSet().size)
    }

    @Test
    fun sintetizzatore_ritentaSoloGliErroriTemporanei() = runBlocking {
        var n = 0
        val p = FakeProvider(behaviour = { n++; if (n == 1) throw TtsException(TtsErrorKind.SERVER, "boom") else byteArrayOf(1) })
        val f = synth(p).fetch("x", "v")
        assertTrue(f.exists()); assertEquals(2, p.calls.size)

        val auth = FakeProvider(behaviour = { throw TtsException(TtsErrorKind.AUTH, "no") })
        try { synth(auth).fetch("x", "v"); fail() } catch (e: TtsException) { assertEquals(TtsErrorKind.AUTH, e.kind) }
        assertEquals(1, auth.calls.size)

        val down = FakeProvider(behaviour = { throw TtsException(TtsErrorKind.NETWORK, "offline") })
        try { synth(down).fetch("x", "v"); fail() } catch (e: TtsException) { assertEquals(TtsErrorKind.NETWORK, e.kind) }
        assertEquals(2, down.calls.size)                 // un solo nuovo tentativo
    }

    @Test
    fun sintetizzatore_testiLunghiSpezzatiEUniti() = runBlocking {
        val p = FakeProvider(maxChars = 20, behaviour = { it.text.toByteArray() })
        val f = synth(p).fetch("Prima frase qui. Seconda frase qui. Terza.", "v")
        assertTrue(p.calls.size >= 2)
        assertTrue(p.calls.all { it.text.length <= 20 })
        assertEquals(p.calls.joinToString("") { it.text }, f.readText())
    }

    @Test
    fun sintetizzatore_annullataLaRichiestaLAudioResta() = runBlocking {
        val p = FakeProvider(behaviour = { Thread.sleep(300); byteArrayOf(5) })
        val s = synth(p)
        val job = launch(Dispatchers.Default) { s.fetch("frase lunga", "v") }
        delay(80)
        job.cancel()
        job.join()
        // il servizio aveva già ricevuto la richiesta: l'audio (pagato) finisce comunque in cache
        var tries = 0
        while (!s.isCached("frase lunga", "v") && tries++ < 50) delay(20)
        assertTrue(s.isCached("frase lunga", "v"))
        assertEquals(1, p.calls.size)
    }

    // ---------------- voci

    @Test
    fun assegnazioneVoci() {
        val pool = listOf(
            CloudVoice("f1", "F1", VoiceGender.FEMALE), CloudVoice("f2", "F2", VoiceGender.FEMALE),
            CloudVoice("m1", "M1", VoiceGender.MALE), CloudVoice("m2", "M2", VoiceGender.MALE)
        )
        val chars = listOf("ANNA", "BRUNO", "CARLA", "DINO", "ELSA")
        val g = mapOf("ANNA" to VoiceGender.FEMALE, "BRUNO" to VoiceGender.MALE, "CARLA" to VoiceGender.FEMALE,
            "DINO" to VoiceGender.MALE, "ELSA" to VoiceGender.FEMALE)
        val a = VoiceAssigner.assign(chars, g, pool, emptyMap())
        assertEquals("f1", a["ANNA"]); assertEquals("m1", a["BRUNO"]); assertEquals("f2", a["CARLA"]); assertEquals("m2", a["DINO"])
        assertTrue(a["ELSA"] in listOf("f1", "f2"))               // finite le voci, si ricomincia dallo stesso genere
        // la scelta fatta a mano resta, e conta come voce già usata
        val b = VoiceAssigner.assign(chars, g, pool, mapOf("ANNA" to "f2"))
        assertEquals("f2", b["ANNA"]); assertEquals("f1", b["CARLA"])
        // genere non disponibile nel servizio: si usa qualunque voce
        val onlyF = VoiceAssigner.assign(listOf("BRUNO"), mapOf("BRUNO" to VoiceGender.MALE), pool.take(2), emptyMap())
        assertEquals("f1", onlyF["BRUNO"])
        // voci senza genere
        val unk = VoiceAssigner.assign(listOf("A", "B"), mapOf("A" to VoiceGender.FEMALE), listOf(CloudVoice("x", "X"), CloudVoice("y", "Y")), emptyMap())
        assertEquals(setOf("x", "y"), unk.values.toSet())
        assertTrue(VoiceAssigner.assign(chars, g, emptyList(), emptyMap()).isEmpty())
    }

    // ---------------- piano di generazione

    @Test
    fun pianoDiGenerazione() {
        val lines = listOf(
            CloudPlanner.Line("ANNA", "Ciao."), CloudPlanner.Line("BRUNO", "Salve."),
            CloudPlanner.Line(null, "(didascalia)"), CloudPlanner.Line("ANNA", "Ciao."),
            CloudPlanner.Line("ANNA", "Come stai?"), CloudPlanner.Line("BRUNO", "  "), CloudPlanner.Line("CARLA", "Eh.")
        )
        val voices = mapOf("ANNA" to "v1", "BRUNO" to "v2")
        val plan = CloudPlanner.plan(lines, "BRUNO", { voices[it] }, { t, v -> t == "Come stai?" && v == "v1" })
        assertEquals(listOf(CloudItem("Ciao.", "v1")), plan.toGenerate)     // BRUNO è l'utente, CARLA non ha voce, doppioni tolti
        assertEquals(1, plan.alreadyCached)
        assertEquals(5, plan.characters)

        val next = CloudPlanner.upcoming(lines, 1, "BRUNO", 2, { voices[it] })
        assertEquals(listOf(CloudItem("Ciao.", "v1"), CloudItem("Come stai?", "v1")), next)
    }

    // ---------------- LineSpeaker

    private class Phone : PhoneVoice {
        val spoken = mutableListOf<String>()
        override suspend fun speak(text: String, pitch: Float, voiceName: String?) { spoken += text }
        override fun stop() {}
    }
    private class Sink(val fail: Boolean = false) : AudioSink {
        val played = mutableListOf<File>()
        override suspend fun play(file: File) { if (fail) throw java.io.IOException("rotto"); played += file }
        override fun stop() {}
    }

    @Test
    fun parlatore_cloudFunziona() = runBlocking {
        val phone = Phone(); val sink = Sink(); val sp = LineSpeaker(phone, sink)
        sp.cloud = synth(FakeProvider())
        sp.speak("Ciao", 1f, null, "v1")
        assertEquals(1, sink.played.size); assertTrue(phone.spoken.isEmpty())
        sp.speak("Ciao", 1f, null, null)                 // nessuna voce cloud: telefono
        assertEquals(listOf("Ciao"), phone.spoken)
    }

    @Test
    fun parlatore_senzaCloudUsaIlTelefono() = runBlocking {
        val phone = Phone(); val sp = LineSpeaker(phone, Sink())
        sp.speak("Ciao", 1f, null, "v1")
        assertEquals(listOf("Ciao"), phone.spoken)
    }

    @Test
    fun parlatore_problemaCloud_ripiegaEAvvisaUnaVolta() = runBlocking {
        var t = 0L
        val phone = Phone(); val sink = Sink()
        val provider = FakeProvider(behaviour = { throw TtsException(TtsErrorKind.AUTH, "chiave sbagliata") })
        val sp = LineSpeaker(phone, sink, { t }, 60_000)
        sp.cloud = synth(provider)
        val problems = mutableListOf<TtsException>()
        sp.onProblem = { problems += it }

        sp.speak("uno", 1f, null, "v"); sp.speak("due", 1f, null, "v"); sp.speak("tre", 1f, null, "v")
        assertEquals(listOf("uno", "due", "tre"), phone.spoken)
        assertEquals(1, provider.calls.size)             // dopo il primo errore il servizio resta in pausa
        assertEquals(1, problems.size)
        assertEquals(TtsErrorKind.AUTH, problems[0].kind)
        assertFalse(sp.cloudUsable())

        t = 61_000                                       // passato un minuto si riprova
        assertTrue(sp.cloudUsable())
        sp.speak("quattro", 1f, null, "v")
        assertEquals(2, provider.calls.size)
        sp.resetFailure(); assertTrue(sp.cloudUsable())
    }

    @Test
    fun parlatore_conServizioInPausaUsaComunqueLaCache() = runBlocking {
        var t = 0L
        val phone = Phone(); val sink = Sink()
        var down = false
        val provider = FakeProvider(behaviour = { if (down) throw TtsException(TtsErrorKind.NETWORK, "offline") else byteArrayOf(1) })
        val sp = LineSpeaker(phone, sink, { t })
        sp.cloud = synth(provider)
        sp.speak("già pronta", 1f, null, "v")            // finisce in cache
        down = true
        sp.speak("nuova", 1f, null, "v")                 // offline: telefono, servizio in pausa
        sp.speak("già pronta", 1f, null, "v")            // in cache: audio cloud anche offline
        assertEquals(2, sink.played.size)
        assertEquals(listOf("nuova"), phone.spoken)
    }

    @Test
    fun parlatore_senzaRipiego_sollevaLErrore() = runBlocking {
        val phone = Phone(); val sp = LineSpeaker(phone, Sink())
        sp.fallbackToPhone = false
        sp.cloud = synth(FakeProvider(behaviour = { throw TtsException(TtsErrorKind.QUOTA, "crediti finiti") }))
        try { sp.speak("x", 1f, null, "v"); fail() } catch (e: TtsException) { assertEquals(TtsErrorKind.QUOTA, e.kind) }
        try { sp.speak("y", 1f, null, "v"); fail() } catch (e: TtsException) { assertEquals(TtsErrorKind.QUOTA, e.kind) }   // anche con il servizio in pausa
        assertTrue(phone.spoken.isEmpty())
    }

    @Test
    fun parlatore_richiestaRifiutata_nonMettеInPausa() = runBlocking {
        val phone = Phone()
        val provider = FakeProvider(behaviour = { if (it.text == "strana") throw TtsException(TtsErrorKind.BAD_REQUEST, "no") else byteArrayOf(1) })
        val sp = LineSpeaker(phone, Sink()); sp.cloud = synth(provider)
        sp.speak("strana", 1f, null, "v")
        assertEquals(listOf("strana"), phone.spoken)
        assertTrue(sp.cloudUsable())
        sp.speak("normale", 1f, null, "v")
        assertEquals(listOf("strana"), phone.spoken)
    }

    @Test
    fun parlatore_fileRotto_siTogliDallaCacheERipiega() = runBlocking {
        val phone = Phone(); val sink = Sink(fail = true)
        val s = synth(FakeProvider()); val sp = LineSpeaker(phone, sink); sp.cloud = s
        val problems = mutableListOf<TtsException>(); sp.onProblem = { problems += it }
        sp.speak("x", 1f, null, "v")
        assertEquals(listOf("x"), phone.spoken)
        assertFalse(s.isCached("x", "v"))
        assertEquals(1, problems.size)
    }

    @Test
    fun parlatore_annullamentoNonViene_scambiatoPerErrore() = runBlocking {
        val phone = Phone()
        val sink = object : AudioSink {
            override suspend fun play(file: File) { throw CancellationException("stop") }
            override fun stop() {}
        }
        val sp = LineSpeaker(phone, sink); sp.cloud = synth(FakeProvider())
        try { sp.speak("x", 1f, null, "v"); fail() } catch (e: CancellationException) { /* giusto */ }
        assertTrue(phone.spoken.isEmpty())
    }
}
