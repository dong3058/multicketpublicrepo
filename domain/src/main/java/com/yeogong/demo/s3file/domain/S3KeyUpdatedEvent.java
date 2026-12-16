package com.yeogong.demo.s3file.domain;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@AllArgsConstructor
public class S3KeyUpdatedEvent {

    private String key;
    private String url;
    private Long refId;
    private S3RefType refType;
}
