package com.melltok.service

import com.melltok.exception.AccountInputException
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream

object AvatarImages {
    const val maxUploadBytes = 2 * 1024 * 1024
    private const val maxSide = 2048
    private const val outputSide = 256
    private const val maxOutputBytes = 131072

    private fun invalid(): Nothing =
        throw AccountInputException("AVATAR_INVALID", "Use a JPEG or PNG of at most 2 MiB and 2048 pixels per side")

    fun normalize(input: ByteArray): ByteArray {
        if (input.isEmpty() || input.size > maxUploadBytes) invalid()
        try {
            MemoryCacheImageInputStream(ByteArrayInputStream(input)).use { stream ->
                val readers = ImageIO.getImageReaders(stream)
                if (!readers.hasNext()) invalid()
                val reader = readers.next()
                try {
                    if (reader.formatName.lowercase() !in setOf("jpeg", "jpg", "png")) invalid()
                    reader.setInput(stream, true, true)
                    val w = reader.getWidth(0); val h = reader.getHeight(0)
                    if (w !in 1..maxSide || h !in 1..maxSide) invalid()
                    val original = reader.read(0) ?: invalid()
                    try {
                        val side = minOf(w, h)
                        val x = (w-side)/2; val y = (h-side)/2
                        val resized = BufferedImage(outputSide, outputSide, BufferedImage.TYPE_INT_RGB)
                        try {
                            val g = resized.createGraphics()
                            try {
                                g.color = Color(32,32,32)
                                g.fillRect(0,0,outputSide,outputSide)
                                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                                g.drawImage(original, 0,0,outputSide,outputSide, x,y,x+side,y+side, null)
                            } finally { g.dispose() }
                            val out = ByteArrayOutputStream()
                            if (!ImageIO.write(resized,"jpeg",out)) invalid()
                            return out.toByteArray().takeIf { it.size <= maxOutputBytes } ?: invalid()
                        } finally { resized.flush() }
                    } finally { original.flush() }
                } finally { reader.dispose() }
            }
        } catch (e: AccountInputException) {
            throw e
        } catch (_: Exception) {
            invalid()
        }
    }
}
