package app.ferry.shizuku;

oneway interface IProgressListener {
    void onProgress(long bytes, int files);
}
