package tv.home

import android.text.Annotation
import android.text.SpannableString
import android.text.Spanned
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.text.Cue
import com.github.avbox.osc.player.engine.SubtitleConsumer
import androidx.media3.extractor.text.*

class AssParser(private val standard: SubtitleParser.Factory = DefaultSubtitleParserFactory()) :
    SubtitleParser.Factory by standard {
    override fun create(format: Format): SubtitleParser {
        val base = standard.create(format)
        if (format.sampleMimeType != MimeTypes.TEXT_SSA) return base
        val head = format.initializationData.getOrNull(1)?.takeIf { it.size in 1..131072 } ?: return base
        return object : SubtitleParser by base {
            override fun parse(data: ByteArray, offset: Int, length: Int, options: SubtitleParser.OutputOptions,
                               output: SubtitleConsumer) {
                val line = if (length in 10..16384) chunk(String(data, offset, length, Charsets.UTF_8)) else null
                base.parse(data, offset, length, options) { group ->
                    val cue = group.cues.singleOrNull()
                    val text = cue?.text
                    if (line == null || text.isNullOrEmpty() || group.durationUs !in 1000..600000000L) {
                        output.accept(group)
                    } else {
                        val value = SpannableString(text)
                        val key = register(Event(head,line,(group.durationUs/1000).toInt()))
                        value.setSpan(Annotation("cattv.ass",key),0,value.length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        output.accept(CuesWithTiming(listOf(cue.buildUpon().setText(value).build()),group.startTimeUs,group.durationUs))
                    }
                }
            }
        }
    }

    class Event(val header: ByteArray,val line: String,val duration: Int) {
        var origin = -1L
    }
    companion object {
        private var id = 0L
        private val recent = LinkedHashMap<String,Event>()
        internal fun chunk(raw: String): String? {
            if (!raw.startsWith("Dialogue:")) return null
            val fields = raw.substringAfter(':').trim().split(',',limit=10)
            if (fields.size != 10 || fields[0].toIntOrNull()==null) return null
            return fields[0]+","+fields.drop(3).joinToString(",")
        }
        @Synchronized private fun register(event: Event): String {
            if (recent.size >= 256) recent.remove(recent.keys.first())
            return (++id).toString().also { recent[it]=event }
        }
        @Synchronized fun event(cue: Cue): Event? {
            val text=cue.text as? Spanned ?: return null
            val key=text.getSpans(0,text.length,Annotation::class.java).firstOrNull { it.key=="cattv.ass" } ?: return null
            return recent[key.value]
        }
    }
}
