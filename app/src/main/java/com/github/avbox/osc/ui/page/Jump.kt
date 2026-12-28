package com.github.avbox.osc.ui.page

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import com.github.avbox.osc.sync.RemoteWatch
import com.github.avbox.osc.util.HistoryHelper
import com.github.avbox.osc.ui.DetailActivity
import com.github.avbox.osc.ui.SearchActivity

private const val REMOTE_RECORD = "remoteRecord"
private const val REMOTE_AT = "remoteSelectedAt"

private fun Bundle.putRemoteRecord(json: String?) {
    if (json == null || HistoryHelper.isIncognito()) return
    putString(REMOTE_RECORD, json)
    putLong(REMOTE_AT, SystemClock.elapsedRealtime())
}

internal fun Intent.takeRemoteRecord(title: String?): String? {
    val json = getStringExtra(REMOTE_RECORD) ?: return null
    val age = SystemClock.elapsedRealtime() - getLongExtra(REMOTE_AT, -300000L)
    if (age !in 0L until 300000L || HistoryHelper.isIncognito()) {
        removeExtra(REMOTE_RECORD)
        return null
    }
    val item = RemoteWatch.parseItem(json) ?: return null
    if (!RemoteWatch.matches(item, title, item.episode, 0L)) return null
    removeExtra(REMOTE_RECORD)
    removeExtra(REMOTE_AT)
    return json
}

fun Context.jumpToDetail(id: String?, sourceKey: String?, title: String?, picture: String?, collect: Boolean = false, doubanScore: Double? = null, doubanId: String? = null, year: Int = 0, altTitle: String? = null, remoteRecord: String? = null) {
    val bundle = Bundle()
    bundle.putRemoteRecord(remoteRecord)
    bundle.putString("id", id.orEmpty())
    bundle.putString("sourceKey", sourceKey.orEmpty())
    bundle.putString("title", title)
    bundle.putString("picture", picture)
    bundle.putInt("year", year)
    bundle.putString("altTitle", altTitle)
    bundle.putBoolean("collect", collect)
    doubanScore?.takeIf { it > 0 && it <= 10 }?.let { bundle.putDouble("doubanScore", it) }
    bundle.putString("doubanId", doubanId)
    startActivity(Intent(this, DetailActivity::class.java).putExtras(bundle))
}

fun Context.jumpToSearch(title: String, remoteRecord: String? = null) {
    val bundle = Bundle()
    bundle.putRemoteRecord(remoteRecord)
    bundle.putString("title", title)
    startActivity(Intent(this, SearchActivity::class.java).putExtras(bundle))
}

fun Context.jumpToSourcePicker(title: String) {
    startActivity(Intent(this, SearchActivity::class.java).putExtra("title", title).putExtra("sourcePicker", true))
}
