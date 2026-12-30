package com.shier.skytools.music.music

import com.shier.skytools.music.MusicPrefs

/** 统一音源接口：三平台都实现这套 */
interface SourceApi {
    val loggedIn: Boolean

    /** 刷新账号信息（昵称/头像），登录了返回 true */
    fun loadAccount(): Boolean

    fun search(query: String): List<Track>

    /** @throws SourceException 拿不到地址时 */
    fun songUrl(track: Track, quality: String): SongUrl

    fun lyrics(track: Track): com.shier.skytools.music.lyrics.Lyrics?

    /** 首页推荐歌单（免登录也有） */
    fun recommend(): List<Playlist>

    /** 排行榜（免登录） */
    fun charts(): List<Playlist>

    /** 歌单/榜单里的歌 */
    fun playlistTracks(playlist: Playlist): List<Track>

    /** 我的歌单（登录后）；未登录返回空 */
    fun myPlaylists(): List<Playlist> = emptyList()
}

/** 音源门面：全局选中音源 + 分发 */
object Sources {
    @JvmStatic @Volatile var selected: MusicSource = MusicSource.NETEASE

    @JvmStatic @JvmOverloads fun api(source: MusicSource = selected): SourceApi = when (source) {
        MusicSource.NETEASE -> NeteaseSource
        MusicSource.QQ -> QqSource
        MusicSource.KUGOU -> KugouSource
    }

    @JvmStatic fun saveSelected() {
        MusicPrefs.selectedSource = selected.key
    }

    @JvmStatic fun loadSelected() {
        selected = MusicSource.of(MusicPrefs.selectedSource)
    }
}
