package com.github.avbox.osc.ui.page

import android.content.Context
import android.widget.Toast
import com.github.avbox.osc.R
import com.github.avbox.osc.api.ApiConfig
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.ui.PartitionListActivity

sealed interface VodCardTarget {
    data class Action(val video: Movie.Video) : VodCardTarget

    data class Folder(val video: Movie.Video) : VodCardTarget

    data class Search(val title: String) : VodCardTarget

    data class Detail(val video: Movie.Video) : VodCardTarget
}

private fun isSearchOnlySource(sourceKey: String?): Boolean {
    if (sourceKey.isNullOrEmpty()) return true
    return ApiConfig.get().getSource(sourceKey)?.isIndexSource == true
}

internal fun Movie.Video.isFolderCard(): Boolean = tag == "folder"

internal fun Movie.Video.hasOpenableDetailId(): Boolean {
    val value = id.orEmpty()
    return value.isNotEmpty() && !value.startsWith("msearch:")
}

fun resolveVodCardTarget(video: Movie.Video): VodCardTarget = resolveVodCardTarget(video, ::isSearchOnlySource)

private fun resolveVodCardTarget(video: Movie.Video, searchOnly: (String?) -> Boolean): VodCardTarget = when {
    !video.action.isNullOrEmpty() -> VodCardTarget.Action(video)
    video.isFolderCard() -> VodCardTarget.Folder(video)
    !searchOnly(video.sourceKey) && video.hasOpenableDetailId() ->
        VodCardTarget.Detail(video)
    else -> VodCardTarget.Search(video.name.orEmpty())
}

fun Context.dispatchVodCardClick(video: Movie.Video, onAction: (Movie.Video) -> Unit = {}) {
    openTarget(video, resolveVodCardTarget(video), onAction)
}

private fun Context.openTarget(video: Movie.Video, target: VodCardTarget, onAction: (Movie.Video) -> Unit) {
    when (target) {
        is VodCardTarget.Action -> onAction(video)
        is VodCardTarget.Folder -> openVodFolder(target.video)
        is VodCardTarget.Search -> jumpToSearch(target.title)
        is VodCardTarget.Detail -> jumpToDetail(
            target.video.id,
            target.video.sourceKey,
            target.video.name,
            target.video.pic,
            doubanScore = target.video.doubanScore,
            doubanId = target.video.doubanId,
            year = target.video.year,
            altTitle = target.video.en,
        )
    }
}

fun Context.openVodCardOrDetail(video: Movie.Video, remoteRecord: String? = null) {
    if (video.isFolderCard()) {
        openVodFolder(video)
        return
    }
    jumpToDetail(video.id, video.sourceKey, video.name, video.pic, doubanScore = video.doubanScore, doubanId = video.doubanId, year = video.year, altTitle = video.en, remoteRecord = remoteRecord)
}

private fun Context.openVodFolder(video: Movie.Video) {
    val folderId = video.id.orEmpty()
    if (folderId.isEmpty()) {
        Toast.makeText(this, getString(R.string.toast_folder_data_missing), Toast.LENGTH_SHORT).show()
        return
    }
    PartitionListActivity.startForFolder(this, folderId, video.name.orEmpty(), video.sourceKey)
}

internal fun Context.dispatchHomeCardClick(
    video: Movie.Video,
    searchOnly: (String?) -> Boolean = ::isSearchOnlySource,
    onAction: (Movie.Video) -> Unit = {},
) {
    val target = resolveVodCardTarget(video, searchOnly)
    if (target is VodCardTarget.Search && target.title.isNotBlank()) {
        jumpToSourcePicker(target.title)
    } else {
        openTarget(video, target, onAction)
    }
}
