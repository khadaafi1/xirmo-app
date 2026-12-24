package so.xirmo.auto

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

object ReceiptBranding {
    data class Owner(val account: String, val company: String)

    fun owner(p: Prefs): Owner? {
        val account = p.userLogin.trim()
        val company = p.licenseName.trim()
        return if (account.isEmpty() || company.isEmpty()) null else Owner(account, company)
    }

    private fun file(ctx: Context, owner: Owner): File {
        val key = "${owner.account.length}:${owner.account}:${owner.company}".toByteArray()
        val name = MessageDigest.getInstance("SHA-256").digest(key).joinToString("") { "%02x".format(it) }
        return File(ctx.filesDir, "receipt-logo-$name.png")
    }

    fun hasLogo(ctx: Context, owner: Owner): Boolean = file(ctx, owner).isFile

    fun load(ctx: Context, owner: Owner): Bitmap? =
        file(ctx, owner).takeIf { it.isFile }?.let {
            BitmapFactory.decodeFile(it.path) ?: throw IOException("The saved receipt logo is invalid")
        }

    fun logoBytes(ctx: Context, owner: Owner): ByteArray? = file(ctx, owner).takeIf { it.isFile }?.let {
        if (it.length() > 6L * 1024 * 1024) throw IOException("Saved receipt logo is too large")
        it.readBytes()
    }

    fun save(ctx: Context, owner: Owner, uri: Uri) {
        val input = ctx.contentResolver.openInputStream(uri) ?: throw IOException("Could not open the selected image")
        val bytes = input.use {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var size = 0
            while (true) {
                val count = it.read(buffer)
                if (count < 0) break
                size += count
                if (size > 4 * 1024 * 1024) throw IOException("Logo must be 4 MB or smaller")
                out.write(buffer, 0, count)
            }
            out.toByteArray()
        }
        saveBytes(ctx, owner, bytes)
    }

    fun validate(bytes: ByteArray) {
        if (bytes.size > 6 * 1024 * 1024) throw IOException("Logo is too large")
        val dimensions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, dimensions)
        if (dimensions.outWidth !in 1..20000 || dimensions.outHeight !in 1..20000)
            throw IOException("Choose a valid image")
    }

    fun saveBytes(ctx: Context, owner: Owner, bytes: ByteArray) {
        validate(bytes)
        val dimensions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, dimensions)
        var sample = 1
        while (maxOf(dimensions.outWidth, dimensions.outHeight) / sample > 1024) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IOException("Could not decode the selected image")
        val temp = File.createTempFile("receipt-logo-", ".tmp", ctx.filesDir)
        try {
            FileOutputStream(temp).use {
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) throw IOException("Could not save the logo")
                it.fd.sync()
            }
            if (!temp.renameTo(file(ctx, owner))) throw IOException("Could not replace the receipt logo")
        } finally {
            bitmap.recycle()
            if (temp.exists() && !temp.delete()) android.util.Log.w("ReceiptBranding", "Could not remove temporary logo")
        }
    }

    fun remove(ctx: Context, owner: Owner) {
        val logo = file(ctx, owner)
        if (logo.exists() && !logo.delete()) throw IOException("Could not remove the receipt logo")
    }
}
