package app.ferry.shizuku;

import app.ferry.shizuku.IProgressListener;

// Runs inside Shizuku as the shell user (UID 2000), which can read and write
// /storage/emulated/0/Android/media/<package>. Every call returns a JSON envelope:
// {"ok":true,"data":...} or {"ok":false,"error":"..."}.
interface IBackupService {
    // Shizuku calls this transaction code to tear the service down.
    void destroy() = 16777114;

    String scan(String packageName) = 1;
    String inspectTarget(String packageName) = 2;
    void forceStop(String packageName) = 3;

    // Writes a tar (optionally gzip) of the WhatsApp folder into `output`, with
    // .ferry_manifest.json as the last entry. Returns the manifest.
    String streamTar(String packageName, in ParcelFileDescriptor output, boolean gzip, IProgressListener listener) = 4;

    // Reads a tar or tar.gz from `input`, extracts into a staging folder, checks every
    // file against the embedded manifest, then moves it into place only if all match.
    String extractTar(String packageName, in ParcelFileDescriptor input, IProgressListener listener) = 5;
}
