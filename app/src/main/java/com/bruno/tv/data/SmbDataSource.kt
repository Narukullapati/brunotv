package com.bruno.tv.data

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import java.io.IOException

/**
 * ExoPlayer DataSource for smb://host/share/dir/file URIs — positioned reads
 * straight off the SMB share, so seeking works without copying the file.
 */
class SmbDataSource : BaseDataSource(/* isNetwork = */ true) {

    private var file: com.hierynomus.smbj.share.File? = null
    private var uri: Uri? = null
    private var pos = 0L
    private var remaining = 0L

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        uri = dataSpec.uri
        val rel = dataSpec.uri.pathSegments.drop(1).joinToString("\\")
        val f = try {
            NasStore.openRead(rel)
        } catch (t: Throwable) {
            throw IOException("smb open failed: ${t.message}", t)
        }
        file = f
        pos = dataSpec.position
        val size = NasStore.sizeOf(f)
        remaining = if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
            size - pos
        } else {
            dataSpec.length
        }
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val want = if (remaining == C.LENGTH_UNSET.toLong()) {
            length
        } else {
            minOf(remaining, length.toLong()).toInt()
        }
        val n = try {
            file!!.read(buffer, pos, offset, want)
        } catch (t: Throwable) {
            throw IOException("smb read failed: ${t.message}", t)
        }
        if (n < 0) return C.RESULT_END_OF_INPUT
        pos += n
        if (remaining != C.LENGTH_UNSET.toLong()) remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        runCatching { file?.close() }
        file = null
        uri = null
        transferEnded()
    }
}

/** Routes smb:// URIs to [SmbDataSource]; everything else to DefaultDataSource. */
class MixedDataSource(context: Context) : DataSource {

    private val smb = SmbDataSource()
    private val def = DefaultDataSource.Factory(context).createDataSource()
    private var active: DataSource = def

    class Factory(private val context: Context) : DataSource.Factory {
        override fun createDataSource(): DataSource = MixedDataSource(context)
    }

    override fun open(dataSpec: DataSpec): Long {
        active = if (dataSpec.uri.scheme == "smb") smb else def
        return active.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        active.read(buffer, offset, length)

    override fun getUri(): Uri? = active.uri

    override fun close() {
        active.close()
    }

    override fun addTransferListener(transferListener: TransferListener) {
        smb.addTransferListener(transferListener)
        def.addTransferListener(transferListener)
    }
}
