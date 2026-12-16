package com.yeogong.demo.admin;

import com.yeogong.demo.admin.dto.KeywordType;
import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Getter
@NoArgsConstructor
public class SearchKeyword {


    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Enumerated(EnumType.STRING)
    private KeywordType keywordType;
    private String keyword;
    private boolean deleted=false;

    public SearchKeyword(KeywordType keywordType, String keyword) {
        this.keywordType = keywordType;
        this.keyword = keyword;
    }

    public void softDelete() {
        this.deleted = true;
    }

    public void restore() {
        this.deleted = false;
    }
}
