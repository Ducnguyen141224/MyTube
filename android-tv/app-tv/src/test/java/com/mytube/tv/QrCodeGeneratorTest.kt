package com.mytube.tv.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QrCodeGeneratorTest {
    @Test
    fun `encodes youtube activate url into valid square qr matrix with finder patterns`() {
        val matrix = QrCodeGenerator.encode("https://www.google.com/device?user_code=ABCD-EFGH")
        assertTrue(matrix.size >= 21)

        // All three 7x7 finder corners must have solid outer corners (0,0), (size-1,0), (0,size-1)
        assertTrue(matrix[0, 0])
        assertTrue(matrix[matrix.size - 1, 0])
        assertTrue(matrix[0, matrix.size - 1])
        // Inner white ring around top-left finder center
        assertFalse(matrix[1, 1])
        // Center dot of top-left finder
        assertTrue(matrix[3, 3])
    }

    @Test
    fun `different urls produce distinct qr matrices`() {
        val a = QrCodeGenerator.encode("http://192.168.1.5:8080/abc123")
        val b = QrCodeGenerator.encode("http://192.168.1.5:8080/xyz987")
        assertFalse(a == b)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `blank content throws`() {
        QrCodeGenerator.encode("   ")
    }
}
