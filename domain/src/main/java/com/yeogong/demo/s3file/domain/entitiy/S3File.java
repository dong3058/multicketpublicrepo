package com.yeogong.demo.s3file.domain.entitiy;

import com.yeogong.demo.s3file.domain.S3RefType;
import jakarta.persistence.*;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Getter
@NoArgsConstructor
@Table(name = "s3_file")
public class S3File {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Enumerated(EnumType.STRING)
    private S3RefType refType;
    @Column(unique = true)
    private String key;
    // 업로드 검증 큐 소비자가 스토리지에 올라간 파일을 끝까지 디코딩해 이미지로 확인했을 때만 true가 된다.
    private boolean isUpdated=false;
    private boolean deleted=false;
    // 업로드는 됐지만 이미지가 아니거나(위장·손상) 용량·해상도 제한을 넘어 업로드 검증에서 거부된 파일. 사유는 아래 컬럼에 남는다.
    private boolean verificationFailed = false;
    @Column(columnDefinition = "TEXT")
    private String verificationFailureReason;

    @Builder
    public S3File(S3RefType refType, String key) {
        this.refType = refType;
        this.key = key;
    }

    public void toggleIsUpdated(){
        this.isUpdated=!this.isUpdated;
    }

    public void markDeleted(){
        this.deleted = true;
    }


}
