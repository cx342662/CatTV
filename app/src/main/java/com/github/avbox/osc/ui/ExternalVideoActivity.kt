package com.github.avbox.osc.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.github.avbox.osc.sourcedata.PushUrlParser
import org.json.JSONObject

class ExternalVideoActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data
        if (intent.action == Intent.ACTION_VIEW && uri != null && uri.scheme in setOf("http", "https", "content", "file")) {
            val headers = JSONObject()
            intent.getStringArrayExtra("headers")?.toList()?.chunked(2)?.filter { it.size == 2 }?.forEach { headers.put(it[0], it[1]) }
            intent.getStringExtra("referer")?.let { headers.put("Referer", it) }
            intent.getStringExtra("user_agent")?.let { headers.put("User-Agent", it) }
            val url = PushUrlParser.withHeaders(uri.toString(), headers)
            startActivity(Intent(this, DetailActivity::class.java)
                .putExtra("id", url).putExtra("sourceKey", PushUrlParser.PUSH_FALLBACK)
                .putExtra("title", intent.getStringExtra("title").orEmpty())
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).setData(uri))
        }
        finish()
    }
}
