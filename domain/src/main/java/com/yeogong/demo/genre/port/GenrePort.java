package com.yeogong.demo.genre.port;

import com.yeogong.demo.genre.GenreEntity;
import com.yeogong.demo.genre.GenreType;
import java.util.Optional;

/** genre 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.genre.adapter.GenrePersistenceAdapter}가 맡는다. */
public interface GenrePort {

    Optional<GenreEntity> findByGenreType(GenreType genreType);
}
