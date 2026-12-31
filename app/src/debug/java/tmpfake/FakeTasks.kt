package tmpfake

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri

/** Temporary stand-in for Tasks.org while reproducing widget bugs on an emulator. */
class FakeTasks : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val day = 86_400_000L
        val now = System.currentTimeMillis()
        return MatrixCursor(projection!!).apply {
            listOf("Overdue one" to -2, "Overdue two" to -1, "Task today" to 0, "Task tomorrow" to 1, "Task later" to 3)
                .forEachIndexed { index, (title, offset) ->
                    addRow(arrayOf<Any>(title, 0, 0, now + offset * day, index + 1L))
                }
        }
    }
}
