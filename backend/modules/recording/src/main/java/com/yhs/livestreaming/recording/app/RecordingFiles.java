package com.yhs.livestreaming.recording.app;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

/** 로컬 녹화 파일 접근(RC-D015 (2)). 구현은 실제 경로가 녹화 루트 안의 일반 파일인지 매번 확인하고 심볼릭 링크를 따라가지 않는다. */
public interface RecordingFiles {

    /** 녹화 루트가 속한 파일시스템의 사용 가능 용량(RC-D030 (1)). 알 수 없으면 비어 있다. */
    OptionalLong usableBytes();

    /** 방송 하나의 폴더만 읽는다. 녹화 파일 형식이 아닌 것은 뺀다. */
    FolderListing list(String streamPathId);

    /** 녹화 파일이 들어 있을 수 있는 방송 폴더의 경로 식별자. 끝까지 읽지 못했으면 비어 있다. */
    Optional<Set<String>> listFolders();

    /**
     * 녹화 루트에 있는 모든 녹화 파일의 상대 경로. 폴더를 하나라도 끝까지 읽지 못했으면 비어 있다. 빈 목록은 파일이 정말 없다는 뜻이다.
     */
    Optional<Set<String>> listAll();

    FileLookup find(String relativePath);

    /** 내용을 읽는다. {@link #find}가 FOUND가 아닐 파일이면 예외다. 닫는 것은 부르는 쪽이다. */
    InputStream open(String relativePath) throws IOException;

    /** 크기와 수정 시각이 마감할 때와 같은지 삭제 직전에 다시 보고 지운다. */
    DeleteResult delete(String relativePath, long expectedSize, Instant expectedModifiedAt);
}
