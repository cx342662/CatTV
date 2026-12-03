package com.github.avbox.osc.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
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
            val url = uri.toString() + if (headers.length() > 0) "@Headers=" + headers.toString() else ""
            startActivity(Intent(this, DetailActivity::class.java)
                .putExtra("id", url).putExtra("sourceKey", "push_fallback")
                .putExtra("title", intent.getStringExtra("title").orEmpty())
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).setData(uri))
        }
        finish()
    }
}
