package app.ferry.transfer

import app.ferry.core.WaApp

/** The plain-text guide saved next to every drive backup. */
object RestoreGuide {
    fun text(app: WaApp, parts: List<String>, gzip: Boolean): String {
        val archive = if (gzip) "whatsapp_backup.tar.gz" else "whatsapp_backup.tar"
        val join = if (parts.size > 1) {
            """
            |   This backup is in ${parts.size} parts. Join them first:
            |     Mac/Linux:  cat $archive.0* > $archive
            |     Windows:    copy /b ${parts.joinToString("+")} $archive
            |""".trimMargin()
        } else ""
        val extract = if (gzip) "tar -xzf $archive" else "tar -xf $archive"
        return """
            |FERRY BACKUP: HOW TO RESTORE YOUR ${app.label.uppercase()} CHATS
            |
            |Use the same phone number as before. If you turned on WhatsApp's
            |end-to-end encrypted backups, you'll also need that password or 64-digit key.
            |
            |WAY 1: WITH THE FERRY APP (recommended)
            |  1. On the new phone, install ${app.label} from the Play Store. Don't open it yet.
            |  2. Install Ferry.apk from this folder, and install and start Shizuku.
            |  3. Open Ferry, tap Restore, and pick this folder.
            |  4. Wait until Ferry says every file was checked.
            |  5. Open ${app.label}, verify your number, and tap Restore when it finds the backup.
            |
            |WAY 2: BY HAND, WITH A COMPUTER
            |$join
            |  1. Extract the archive:  $extract
            |     You'll get a folder called "${app.folderName}".
            |  2. Optional check:  sha256sum -c manifest.sha256
            |  3. Install ${app.label} on the new phone. Don't open it yet.
            |  4. Connect the phone to the computer (File transfer mode) and copy the
            |     "${app.folderName}" folder into:
            |       Internal storage/Android/media/${app.packageName}/
            |  5. Open ${app.label}, verify your number, and tap Restore.
            |
            |Files in this folder:
            |  ${parts.joinToString("\n|  ")}   your chats and media
            |  manifest.sha256        a fingerprint of every file
            |  ferry.json             details Ferry reads when restoring
            |  Ferry.apk              the Ferry app, to install without internet
            |  RESTORE_INSTRUCTIONS.txt  this guide
            |""".trimMargin()
    }
}
