/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TtModelsTest {
    @Test
    fun `daemon transcript`() {
        val t = Transcript.parse(
            """{"text":"Hallo zusammen","detected_language":"de","source":"daemon","model":"large-v3","polished":true,"ts":1763800000000,"status":"done"}"""
        )
        assertThat(t).isEqualTo(Transcript("Hallo zusammen", TranscriptStatus.Done, "de", TranscriptSource.Daemon, "large-v3", true, 1763800000000))
        assertThat(TranscriptOrigin.of(t).kind).isEqualTo(TranscriptOrigin.Kind.Automatic)
    }

    @Test
    fun `old server shape reads as a finished transcript`() {
        val t = Transcript.parse("""{"text":"hi","detected_language":"en"}""")
        assertThat(t.status).isEqualTo(TranscriptStatus.Done)
        assertThat(t.source).isNull()
        assertThat(TranscriptOrigin.of(t).kind).isEqualTo(TranscriptOrigin.Kind.JustNow)
    }

    @Test
    fun `nothing stored, unknown and malformed fields`() {
        assertThat(Transcript.parse("""{"text":"","status":"none"}""").status).isEqualTo(TranscriptStatus.None)
        val t = Transcript.parse("""{"text":"x","status":"weird","source":"cloud","polished":"yes","ts":"soon"}""")
        assertThat(t.status).isEqualTo(TranscriptStatus.Done)
        assertThat(t.source).isNull()
        assertThat(t.polished).isFalse()
        assertThat(t.ts).isNull()
        assertThat(Transcript.parse("garbage").status).isEqualTo(TranscriptStatus.None)
    }

    @Test
    fun `transcript survives the disk cache`() {
        val t = Transcript("Ciao", TranscriptStatus.Done, "it", TranscriptSource.Live, "large-v3-turbo", false, 5L)
        assertThat(Transcript.parse(t.toJson())).isEqualTo(t)
    }

    @Test
    fun `live transcript hides its time`() {
        val t = Transcript("x", TranscriptStatus.Done, source = TranscriptSource.Live, ts = 5L)
        assertThat(TranscriptOrigin.of(t).ts).isNull()
    }

    @Test
    fun `translation results`() {
        val ok = TranslationResult.parse(
            """{"ok":true,"translated":"Hi, how are you?","detected_source":"it","target":"en","reason":"translated","confidence":0.9,"engine":"argos"}""",
            "Ciao, come stai?",
            "en",
        )
        assertThat(ok.ok).isTrue()
        assertThat(ok.translated).isEqualTo("Hi, how are you?")
        val same = TranslationResult.parse("""{"ok":false,"translated":"Hello","detected_source":"en","target":"en","reason":"same-language"}""", "Hello", "en")
        assertThat(same.isSameLanguage).isTrue()
        val broken = TranslationResult.parse("{}", "orig", "de")
        assertThat(broken.translated).isEqualTo("orig")
        assertThat(broken.target).isEqualTo("de")
        assertThat(TranslationResult.parse(ok.toJson(), "", "en")).isEqualTo(ok)
    }

    @Test
    fun `encrypted voice note key material, as Cinny sends it`() {
        val json = """{"url":"mxc://chagai.website/abc","key":{"kty":"oct","key_ops":["encrypt","decrypt"],"alg":"A256CTR","k":"qcHVMSgYg-71CauWBezXI5qkaRb0LuIy-Wx5kIaHMIA","ext":true},
            "iv":"X85+XgHN+HEAAAAAAAAAAA","hashes":{"sha256":"5qG4fFnbbVdlAB1Q72JDKwCagV6Dbkx9uds4rSak37c"},"v":"v2"}"""
        val f = EncryptedFileJson.toRequestFile(json)!!
        assertThat(f.keys).containsExactly("url", "key", "iv", "hashes")
        assertThat(f["key"].toString()).isEqualTo("""{"k":"qcHVMSgYg-71CauWBezXI5qkaRb0LuIy-Wx5kIaHMIA"}""")
        assertThat(EncryptedFileJson.toRequestFile(null)).isNull()
        assertThat(EncryptedFileJson.toRequestFile("\"mxc://chagai.website/plain\"")).isNull()
    }

    @Test
    fun `language labels`() {
        assertThat(TtLanguages.label("it")).isEqualTo("🇮🇹 Italian")
        assertThat(TtLanguages.name("xx")).isEqualTo("XX")
        assertThat(TtLanguages.flag(null)).isEqualTo("🌐")
    }
}
