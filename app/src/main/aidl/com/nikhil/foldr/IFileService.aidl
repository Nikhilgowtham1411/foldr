package com.nikhil.foldr;

import android.os.ParcelFileDescriptor;

interface IFileService {
    // Reserved transaction id: Shizuku calls this to stop the user service.
    void destroy() = 16777114;

    // Entry format: "d|f \t size \t mtime \t fullPath"
    String[] list(String dir) = 1;
    String stat(String path) = 2;
    boolean mkdirs(String path) = 3;
    boolean delete(String path) = 4;
    boolean rename(String from, String to) = 5;
    ParcelFileDescriptor openRead(String path) = 6;
    ParcelFileDescriptor openWrite(String path) = 7;
}
