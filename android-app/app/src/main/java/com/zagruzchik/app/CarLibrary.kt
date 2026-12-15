package com.zagruzchik.app

import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession.ControllerInfo
import com.google.common.util.concurrent.Futures

/** Only trusted system controllers receive personal catalogue entries. No external URI is resolved. */
internal open class CarLibrary : MediaLibrarySession.Callback {
    private fun folder(id:String, name:String) = MediaItem.Builder().setMediaId(id)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(name).setIsBrowsable(true)
            .setIsPlayable(false).setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).build()).build()
    private val root = folder("sa.root","SoundAura")
    private val folders = listOf(folder("sa.likes","Любимое"),folder("sa.queue","Очередь"),
        folder("sa.recent","Недавние"),folder("sa.lists","Плейлисты"))
    private fun tracks(id:String) = when(id) {
        "sa.likes" -> Library.favorites
        "sa.queue" -> Playback.queueSnapshot().second.map { it.track }
        "sa.recent" -> History.all.filter { it.kind==Kind.MUSIC }.map { it.track }
        else -> if(id.startsWith("sa.list.")) Library.playlist(id.removePrefix("sa.list."))?.tracks.orEmpty() else emptyList()
    }
    private fun find(query:String):List<Track> {
        val text = query.trim()
        if(text.isEmpty()) return emptyList()
        return (Library.favorites.asSequence()+Library.playlists.asSequence().flatMap { it.tracks.asSequence() }+
            tracks("sa.recent").asSequence()).filter { it.label.contains(text,true) }.distinctBy(Library::key).take(100).toList()
    }
    private data class Selection(val parent:String,val key:String,val query:String?)
    private val shown = android.util.LruCache<String,Selection>(2048)
    private fun song(parent:String, t:Track, query:String?=null):MediaItem {
        val key = Library.key(t)
        val id = "sa.song."+java.util.UUID.nameUUIDFromBytes("$parent\u0000$query\u0000$key".toByteArray())
        shown.put(id, Selection(parent,key,query))
        return MediaItem.Builder().setMediaId(id).setMediaMetadata(MediaMetadata.Builder()
            .setTitle(t.title).setArtist(t.artist).setIsPlayable(true).setIsBrowsable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).build()).build()
    }
    protected fun selection(item:MediaItem):Pair<List<Track>,Int>? {
        val entry = shown.get(item.mediaId)
        val query = entry?.query ?: item.requestMetadata.searchQuery
        val list = if(entry!=null && entry.query==null) tracks(entry.parent) else find(query ?: return null)
        val index = if(entry==null) 0 else list.indexOfFirst { Library.key(it)==entry.key }
        return if(index in list.indices) list to index else null
    }
    private fun <T> page(all:List<T>, index:Int, size:Int):List<T> {
        if (index<0 || size<=0) return emptyList()
        val start = index.toLong()*size
        if(start>=all.size) return emptyList()
        return all.subList(start.toInt(),minOf(start+size,all.size.toLong()).toInt())
    }
    override fun onGetLibraryRoot(session:MediaLibrarySession,browser:ControllerInfo,params:LibraryParams?) =
        Futures.immediateFuture(LibraryResult.ofItem(root,params))
    override fun onGetChildren(session:MediaLibrarySession,browser:ControllerInfo,parentId:String,page:Int,pageSize:Int,params:LibraryParams?) =
        Futures.immediateFuture(LibraryResult.ofItemList(when {
            !browser.isTrusted -> emptyList()
            parentId==root.mediaId -> page(folders,page,pageSize)
            parentId=="sa.lists" -> page(Library.playlists,page,pageSize).map { folder("sa.list."+it.id,it.name) }
            else -> page(tracks(parentId),page,pageSize).map { song(parentId,it) }
        },params))
    override fun onSearch(session:MediaLibrarySession,browser:ControllerInfo,query:String,params:LibraryParams?):com.google.common.util.concurrent.ListenableFuture<LibraryResult<Void>> {
        session.notifySearchResultChanged(browser,query,if(browser.isTrusted) find(query).size else 0,params)
        return Futures.immediateFuture(LibraryResult.ofVoid())
    }
    override fun onGetSearchResult(session:MediaLibrarySession,browser:ControllerInfo,query:String,page:Int,pageSize:Int,params:LibraryParams?) =
        Futures.immediateFuture(LibraryResult.ofItemList(if(browser.isTrusted)
            page(find(query),page,pageSize).map { song("sa.search",it,query) } else emptyList(),params))
}
