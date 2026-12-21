package ir.hesabyar.app

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal fun pcmFixture(file: File): ShortArray {
    val bytes = file.readBytes()
    require(bytes.size % 2 == 0)
    return ShortArray(bytes.size / 2).also {
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it)
    }
}
