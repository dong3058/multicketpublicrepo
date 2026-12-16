package com.yeogong.demo.genre.adapter;

import com.yeogong.demo.genre.GenreEntity;
import com.yeogong.demo.genre.GenreRepository;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.genre.port.GenrePort;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link GenrePort}의 JPA/QueryDSL 구현 — {@link GenreRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class GenrePersistenceAdapter implements GenrePort {

    private final GenreRepository genreRepository;

    @Override
    public Optional<GenreEntity> findByGenreType(GenreType genreType) {
        return genreRepository.findByGenreType(genreType);
    }
}
