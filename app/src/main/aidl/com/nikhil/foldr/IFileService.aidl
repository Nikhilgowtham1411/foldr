package com.nikhil.foldr;

import android.os.ParcelFileDescriptor;

interface IFileService {
    // Reserved transaction id: Shizuku calls this to stop the user service.
    void destroy() = 16777114;

    // Entry format: "d|f \t size \t mtime \t fullPath"
    String[] list(String dir);
    String stat(String path);
    boolean mkdirs(String path);
    boolean delete(String path);
    boolean rename(String from, String to);
    ParcelFileDescriptor openRead(String path);
    ParcelFileDescriptor openWrite(String path);
}
