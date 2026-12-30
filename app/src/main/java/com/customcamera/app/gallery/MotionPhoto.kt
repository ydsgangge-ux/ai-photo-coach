package com.customcamera.app.gallery

import android.content.ContentResolver
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Date

/**
 * Reads and writes Motion Photo JPEGs: a normal JPEG with an XMP packet that
 * records the size of an MP4 clip appended after the JPEG data. The format is
 * the one Google Photos / Android motion photos use (GCamera:MicroVideoOffset).
 */
object MotionPhoto {

    private const val XMP_HEADER = "http://ns.adobe.com/xap/1.0/\u0000"
    private const val SCAN_BYTES = 128 * 1024
    private val OFFSET_RE = Regex("GCamera:MicroVideoOffset=\"(\\d+)\"")

    /**
     * Builds a single JPEG containing [cover] (or a frame extracted from [video]
     * when the cover is missing) followed by [video] and its XMP motion metadata.
     */
    fun combine(resolver: ContentResolver, cover: File?, video: File, stereo: Boolean = false): Uri {
        if (!video.isFile || video.length() < 1024) throw IllegalStateException("empty motion clip")
        val coverBytes = if (cover != null && cover.isFile && cover.length() > 0) cover.readBytes() else extractCoverJpeg(video)
        val videoBytes = video.readBytes()
        val combined = withXmp(coverBytes, videoBytes)
        val target = if (stereo) MediaStoreHelper.stereoMotionTarget(Date()) else MediaStoreHelper.motionTarget(Date())
        return MediaStoreHelper.publish(resolver, target) { it.write(combined) }
    }

    /** True when the JPEG at [uri] carries a readable appended MP4 clip. */
    fun isMotionPhoto(resolver: ContentResolver, uri: Uri): Boolean = videoOffset(resolver, uri) != null

    /**
     * Copies the appended MP4 of the motion photo at [uri] into a cache file so a
     * VideoView can play it. Returns null when the image is not a motion photo.
     */
    fun extractVideo(resolver: ContentResolver, uri: Uri, cacheDir: File): File? {
        val offset = videoOffset(resolver, uri) ?: return null
        val out = File(cacheDir, "motion_play_" + System.currentTimeMillis() + ".mp4")
        return try {
            val input = resolver.openInputStream(uri) ?: return null
            input.use { stream ->
                var skipped = 0L
                while (skipped < offset) {
                    val n = stream.skip(offset - skipped)
                    if (n > 0) {
                        skipped += n
                    } else if (stream.read() >= 0) {
                        skipped++
                    } else {
                        return null
                    }
                }
                FileOutputStream(out).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = stream.read(buffer)
                        if (n <= 0) break
                        output.write(buffer, 0, n)
                        total += n
                    }
                    if (total < 1024) {
                        out.delete()
                        return null
                    }
                }
            }
            out
        } catch (e: Exception) {
            out.delete()
            null
        }
    }

    /** Start offset of the appended MP4, derived from the XMP offset counted from EOF. */
    private fun videoOffset(resolver: ContentResolver, uri: Uri): Long? {
        val size = runCatching { resolver.openFileDescriptor(uri, "r")?.use { it.statSize } }.getOrNull() ?: return null
        if (size <= 0) return null
        val head = runCatching { resolver.openInputStream(uri)?.use { readUpTo(it, SCAN_BYTES) } }.getOrNull() ?: return null
        val match = OFFSET_RE.find(String(head, Charsets.ISO_8859_1)) ?: return null
        val tail = match.groupValues[1].toLongOrNull() ?: return null
        if (tail <= 0 || tail >= size) return null
        return size - tail
    }

    private fun readUpTo(input: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var remaining = limit
        while (remaining > 0) {
            val n = input.read(buffer, 0, minOf(buffer.size, remaining))
            if (n <= 0) break
            out.write(buffer, 0, n)
            remaining -= n
        }
        return out.toByteArray()
    }

    private fun extractCoverJpeg(video: File): ByteArray {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(video.absolutePath)
            val frame = retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.frameAtTime
                ?: throw IllegalStateException("no video frame")
            val out = ByteArrayOutputStream()
            frame.compress(Bitmap.CompressFormat.JPEG, 92, out)
            return out.toByteArray()
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun withXmp(jpeg: ByteArray, video: ByteArray): ByteArray {
        if (jpeg.size < 4 || (jpeg[0].toInt() and 0xFF) != 0xFF || (jpeg[1].toInt() and 0xFF) != 0xD8) {
            throw IllegalStateException("cover is not a JPEG")
        }
        val payload = XMP_HEADER.toByteArray(Charsets.ISO_8859_1) + buildXmp(video.size).toByteArray(Charsets.UTF_8)
        if (payload.size + 2 > 0xFFFF) throw IllegalStateException("XMP too large")
        val out = ByteArrayOutputStream(jpeg.size + video.size + payload.size + 8)
        out.write(0xFF)
        out.write(0xD8)
        out.write(0xFF)
        out.write(0xE1)
        val length = payload.size + 2
        out.write((length shr 8) and 0xFF)
        out.write(length and 0xFF)
        out.write(payload)
        out.write(jpeg, 2, jpeg.size - 2)
        out.write(video)
        return out.toByteArray()
    }

    private fun buildXmp(videoSize: Int): String {
        val bom = "\uFEFF"
        return "<?xpacket begin=\"$bom\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>\n" +
            "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\">\n" +
            " <rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">\n" +
            "  <rdf:Description rdf:about=\"\"\n" +
            "   xmlns:GCamera=\"http://ns.google.com/photos/1.0/camera/\"\n" +
            "   xmlns:Container=\"http://ns.google.com/photos/1.0/container/\"\n" +
            "   xmlns:Item=\"http://ns.google.com/photos/1.0/container/item/\"\n" +
            "   GCamera:MotionPhoto=\"1\"\n" +
            "   GCamera:MotionPhotoVersion=\"1\"\n" +
            "   GCamera:MotionPhotoPresentationTimestampUs=\"0\"\n" +
            "   GCamera:MicroVideo=\"1\"\n" +
            "   GCamera:MicroVideoVersion=\"1\"\n" +
            "   GCamera:MicroVideoOffset=\"$videoSize\"\n" +
            "   GCamera:MicroVideoPresentationTimestampUs=\"0\">\n" +
            "   <Container:Directory>\n" +
            "    <rdf:Seq>\n" +
            "     <rdf:li rdf:parseType=\"Resource\">\n" +
            "      <Container:Item Item:Mime=\"image/jpeg\" Item:Semantic=\"Primary\" Item:Length=\"0\" Item:Padding=\"0\"/>\n" +
            "     </rdf:li>\n" +
            "     <rdf:li rdf:parseType=\"Resource\">\n" +
            "      <Container:Item Item:Mime=\"video/mp4\" Item:Semantic=\"MotionPhoto\" Item:Length=\"$videoSize\" Item:Padding=\"0\"/>\n" +
            "     </rdf:li>\n" +
            "    </rdf:Seq>\n" +
            "   </Container:Directory>\n" +
            "  </rdf:Description>\n" +
            " </rdf:RDF>\n" +
            "</x:xmpmeta>\n" +
            "<?xpacket end=\"w\"?>"
    }
}
