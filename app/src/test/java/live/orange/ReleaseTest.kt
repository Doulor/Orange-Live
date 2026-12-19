package live.orange

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import java.util.Locale

class ReleaseTest {
    @Test fun localesAndTranscription() {
        assertEquals("zh-TW",systemLanguage(Locale.TAIWAN).tag)
        assertEquals("zh-CN",systemLanguage(Locale.SIMPLIFIED_CHINESE).tag)
        assertEquals("es-ES",systemLanguage(Locale.forLanguageTag("es-MX")).tag)
        assertEquals("en-US",systemLanguage(Locale.forLanguageTag("xx-ZZ")).tag)
        assertTrue(languages.size>=9)
        for(lang in languages) {
            assertTrue(translations.values.all { it[lang.column].isNotBlank() })
            assertTrue(lang.text("Settings").isNotEmpty())
            val msg=JSONObject(setup(Gateway("example",listOf("Kore")),"Kore",lang.tag)).getJSONObject("setup")
            assertEquals(lang.tag,msg.getJSONObject("inputAudioTranscription").getJSONArray("languageCodes").getString(0))
        }
    }
    @Test fun preRollCopiesAndOrdersFramesAndCancels() {
        val got=mutableListOf<Int>()
        val q=VoiceGate(16)
        val frame=byteArrayOf(1,2)
        assertTrue(q.send(frame,2)); frame[0]=3
        assertTrue(q.send(frame,2)); assertTrue(got.isEmpty())
        val batches=mutableListOf<Int>()
        assertTrue(q.ready { bytes,n -> batches.add(n);got.addAll(bytes.take(n).map(Byte::toInt));true })
        assertEquals(listOf(4),batches)
        frame[0]=5; assertTrue(q.send(frame,2))
        assertEquals(listOf(1,2,3,2,5,2),got)
        q.close(); q.send(frame,2); assertEquals(6,got.size)
        val abandoned=VoiceGate(2)
        assertTrue(abandoned.send(frame,2)); assertFalse(abandoned.send(frame,2))
        abandoned.close(); assertFalse(abandoned.ready { _,_ -> fail();true })
    }
    @Test fun fiveSecondsOfSpeechKeepTheirExactOrderAndStopOnFailure() {
        val input=ByteArray(160000){(it*13).toByte()}
        val q=VoiceGate()
        for(i in input.indices step 640) assertTrue(q.send(input.copyOfRange(i,i+640),640))
        val sent=java.io.ByteArrayOutputStream()
        val batches=mutableListOf<ByteArray>()
        assertTrue(q.ready { bytes,n -> assertTrue(n<=6400);sent.write(bytes,0,n);batches.add(bytes);true })
        assertArrayEquals(input,sent.toByteArray()); assertEquals(25,batches.size)
        assertTrue(batches.all { frame -> frame.all {it==0.toByte()} })
        val failed=VoiceGate()
        repeat(15){assertTrue(failed.send(input,640))}
        assertFalse(failed.ready { _,_->false });assertFalse(failed.ready { _,_->fail();true })
    }
    @Test fun everyLanguageHasRealMapCoverage() {
        val raw=java.io.File("src/main/assets/globe.bin").readBytes()
        assertTrue(raw.size>40000);assertEquals(0,raw.size%8)
        val data=java.nio.ByteBuffer.wrap(raw)
        val highlighted=mutableSetOf<String>()
        while(data.hasRemaining()) {
            val lon=data.short/100f;val lat=data.short/100f
            val primary=data.short.toInt();val secondary=data.short.toInt()
            assertEquals(0,primary and secondary)
            if(lon in -105f..-80f && lat in 33f..42f) assertEquals("US must not glow for Chinese",0,(primary or secondary) and 1)
            for(lang in languages) if(primary and lang.mask!=0 && kotlin.math.abs(lon-lang.lon)<3 && kotlin.math.abs(lat-lang.lat)<3) highlighted.add(lang.tag)
        }
        assertEquals(languages.map {it.tag}.toSet(),highlighted)
    }
    @Test fun draftIsClearedOnlyAfterTransportAcceptsTheText() {
        val outbox=TextOutbox()
        outbox.draft="  hello 🍊  "
        outbox.stage();outbox.cancel()
        assertNull(outbox.flush {fail("cancelled");true})
        assertEquals("  hello 🍊  ",outbox.draft)
        outbox.stage();assertNull(outbox.flush {false})
        assertEquals("  hello 🍊  ",outbox.draft)
        outbox.stage();assertEquals("hello 🍊",outbox.flush {it=="hello 🍊"})
        assertEquals("",outbox.draft)
        outbox.draft="first";outbox.stage();outbox.draft="second"
        assertEquals("first",outbox.flush {true});assertEquals("second",outbox.draft)
    }
    @Test fun scopedCredentialsAndGraphemes() {
        assertEquals("",accessFor("https://a.example","https://b.example","old",""))
        assertEquals("old",accessFor("https://a.example","https://a.example","old",""))
        assertEquals("new",accessFor("https://a.example","https://b.example","old","new"))
        assertEquals(listOf("你","好","🍊","é"),glyphs("你好🍊é"))
    }
}
