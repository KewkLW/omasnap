package fabscreen.libraries.legacy.lib.serialport;

import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public class SerialPort {
    private FileDescriptor mFd;
    private FileInputStream mIn;
    private FileOutputStream mOut;

    static {
        System.loadLibrary("serial-port");
    }

    private static native FileDescriptor open(String path, int baudrate, int flags);
    public native void close();

    public SerialPort(String path, int baudrate) throws IOException {
        mFd = open(path, baudrate, 0);
        if (mFd == null) {
            throw new IOException("Failed to open serial port: " + path);
        }
        mIn = new FileInputStream(mFd);
        mOut = new FileOutputStream(mFd);
    }

    public InputStream getInputStream() { return mIn; }
    public OutputStream getOutputStream() { return mOut; }
}
