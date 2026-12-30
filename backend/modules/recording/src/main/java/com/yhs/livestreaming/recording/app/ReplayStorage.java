package com.yhs.livestreaming.recording.app;

import java.io.InputStream;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * 다시보기 객체 Storage(RC-D052). 부를 때마다 요청을 되풀이하지 않고 한 번만 보낸다. 다시 할지와 언제 할지는 부르는 쪽이 정한다. 오래 걸리므로
 * 트랜잭션 밖에서, 한 스레드에서만 부른다.
 */
public interface ReplayStorage {

    /** 설정이 모두 있고 형식이 맞는지. 아니면 다른 메서드를 부르지 않는다. */
    boolean isConfigured();

    /** 버킷에 닿는지 요청 한 번으로 확인한다. */
    void checkAccess() throws UploadException;

    Optional<StoredObject> find(String key) throws UploadException;

    /**
     * 조각으로 나눠 올리고 완성한다. 같은 이름의 객체가 있으면 덮어쓰지 않는다. 읽은 내용이 주어진 해시·크기와 다르면 완성하지 않는다. 끝내지
     * 못하면 올리던 조각을 취소한다.
     *
     * @return 올린 내용으로 계산한 크기와 ETag. 정상으로 돌아왔을 때만 이번 호출이 객체를 만든 것이다
     */
    StoredObject upload(String key, InputStream content, long sizeBytes, String sha256, BooleanSupplier cancelled)
            throws UploadException;

    void delete(String key) throws UploadException;

    /** 다시보기 객체 전부. 끝까지 읽지 못하면 예외다. */
    List<ListedObject> list() throws UploadException;

    /** 끝나지 않은 다시보기 업로드를 모두 취소한다. 진행 중인 업로드가 없을 때만 부른다. @return 취소한 수 */
    int abortUnfinished() throws UploadException;
}
