package org.telegram.messenger.tgplus.asr;

import java.util.List;

/**
 * One downloadable on-device speech model: the single tarball sherpa-onnx publishes for it (checked by size and
 * SHA-256) and the files unpacked from it (each checked again). See ParakeetModel and NemotronModel.
 */
public final class ModelPackage {

    public final String id;
    public final String displayName;
    public final String archiveUrl;
    public final String archiveName;
    public final long archiveBytes;
    public final String archiveSha256;
    public final List<ParakeetModel.Entry> files;

    public ModelPackage(String id, String displayName, String archiveUrl, String archiveName, long archiveBytes,
                        String archiveSha256, List<ParakeetModel.Entry> files) {
        this.id = id;
        this.displayName = displayName;
        this.archiveUrl = archiveUrl;
        this.archiveName = archiveName;
        this.archiveBytes = archiveBytes;
        this.archiveSha256 = archiveSha256;
        this.files = files;
    }

    /** Bytes the unpacked files take on the phone. */
    public long installedBytes() {
        long total = 0;
        for (ParakeetModel.Entry e : files) total += e.size;
        return total;
    }

    /** Free space needed to download and unpack: the archive and the files exist side by side for a while. */
    public long requiredFreeBytes() {
        return archiveBytes + installedBytes() + 100L * 1024 * 1024;
    }
}
