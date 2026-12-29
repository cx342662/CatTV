package com.github.avbox.osc.ui

import com.github.avbox.osc.sourcedata.PushUrlParser

internal object DetailResponseGuard {

    fun isCurrent(requestToken: Int, responseToken: Int?): Boolean =
        responseToken != null && responseToken == requestToken

    fun isUnloadableTarget(vodId: String, sourceMissing: Boolean, sourceKey: String? = null): Boolean =
        vodId.isEmpty() || vodId.startsWith("msearch:") ||
            (sourceMissing && sourceKey != PushUrlParser.PUSH_FALLBACK)
}
