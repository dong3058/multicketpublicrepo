package com.yeogong.demo.s3file.domain;

import java.util.Arrays;

public enum FileType {

    JPEG("jpg", "image/jpeg", "img"),
    PNG("png", "image/png", "img"),
    //GIF("gif", "image/gif", "img"),
    // PDF( "pdf", "application/pdf", "doc"),
    WEBP("webp", "image/webp", "img");

    private final String extension;
    private final String mimeType;
    private final String folderName;

    FileType( String extension, String mimeType, String folderName) {

        this.extension = extension;
        this.mimeType = mimeType;
        this.folderName = folderName;
    }

    public static FileType fromMimeType(String mimeType) {
        return Arrays.stream(values())
                .filter(type -> type.mimeType.equalsIgnoreCase(mimeType))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("지원하지 않는 파일 형식입니다: " + mimeType));
    }

    public String getExtension() { return extension; }
    public String getMimeType() { return mimeType; }
    public String getFolderName() { return folderName; }
}
