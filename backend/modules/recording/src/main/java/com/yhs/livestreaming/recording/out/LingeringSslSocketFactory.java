package com.yhs.livestreaming.recording.out;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import javax.net.ssl.SSLSocketFactory;

/**
 * 닫을 때 정한 시간만 기다리는 TLS 소켓을 만든다. {@code SSLSocket.close()}는 종료 알림을 보내려고 쓰기 잠금을 기다리는데, 기본값은
 * 무한이다. 상대가 받기를 멈춰 쓰는 중에 막히면 제한 시간이 지나 연결을 닫으려는 스레드까지 함께 막힌다. {@code SO_LINGER}가 있으면 그만큼만
 * 기다리고 소켓을 끊는다.
 */
final class LingeringSslSocketFactory extends SSLSocketFactory {

    private static final int LINGER_SECONDS = 1;
    private final SSLSocketFactory delegate;

    LingeringSslSocketFactory(SSLSocketFactory delegate) {
        this.delegate = delegate;
    }

    private static Socket lingering(Socket socket) throws IOException {
        socket.setSoLinger(true, LINGER_SECONDS);
        return socket;
    }

    @Override
    public String[] getDefaultCipherSuites() {
        return delegate.getDefaultCipherSuites();
    }

    @Override
    public String[] getSupportedCipherSuites() {
        return delegate.getSupportedCipherSuites();
    }

    @Override
    public Socket createSocket() throws IOException {
        return lingering(delegate.createSocket());
    }

    @Override
    public Socket createSocket(Socket socket, String host, int port, boolean autoClose) throws IOException {
        return lingering(delegate.createSocket(socket, host, port, autoClose));
    }

    @Override
    public Socket createSocket(String host, int port) throws IOException {
        return lingering(delegate.createSocket(host, port));
    }

    @Override
    public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
        return lingering(delegate.createSocket(host, port, localHost, localPort));
    }

    @Override
    public Socket createSocket(InetAddress host, int port) throws IOException {
        return lingering(delegate.createSocket(host, port));
    }

    @Override
    public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort)
            throws IOException {
        return lingering(delegate.createSocket(address, port, localAddress, localPort));
    }
}
