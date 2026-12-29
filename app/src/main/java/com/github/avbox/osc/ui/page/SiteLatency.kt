package com.github.avbox.osc.ui.page

import com.github.avbox.osc.bean.SourceBean

// A Spider's homepage may request account authorization. Browsing the list must never invoke it.
internal fun SourceBean.passiveProbeUrl(): String? {
    if (manualOnly || (type != 0 && type != 1 && type != 4)) return null
    return api?.takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }
}
