package com.yhs.livestreaming.recording.app;

import java.util.List;

/**
 * 방송 폴더 조회 결과. 폴더가 아직 없으면 읽을 수 있고 파일이 없는 것이고({@code readable=true}, 빈 목록), 녹화 루트가 없거나 읽지
 * 못하면 {@code readable=false}다. 둘을 섞으면 남아 있는 영상을 "없음"으로 확정할 수 있다.
 */
public record FolderListing(boolean readable, List<ObservedFile> files) {

    public static FolderListing of(List<ObservedFile> files) {
        return new FolderListing(true, List.copyOf(files));
    }

    public static FolderListing unreadable() {
        return new FolderListing(false, List.of());
    }
}
