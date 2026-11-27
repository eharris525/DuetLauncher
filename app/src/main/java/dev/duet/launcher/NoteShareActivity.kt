package dev.duet.launcher

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * "Duet Notes" in Android's Share menu: saves the shared text (a Claude reply, a link, a
 * snippet from anywhere) as a note, says so, and closes without showing anything else.
 */
class NoteShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
        val full = when {
            subject.isNotEmpty() && text.isNotEmpty() && !text.startsWith(subject) -> "$subject\n$text"
            text.isNotEmpty() -> text
            else -> subject
        }
        // Which app shared it, so the note can say "From Claude".
        val source = referrer?.takeIf { it.scheme == "android-app" }?.host ?: callingPackage
        val saved = NotesStore.add(full, source?.takeIf { it != packageName })
        Toast.makeText(this, if (saved != null) "Saved to Duet Notes" else if (full.isEmpty()) "Nothing to save" else "Already in Duet Notes", Toast.LENGTH_SHORT).show()
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
}
