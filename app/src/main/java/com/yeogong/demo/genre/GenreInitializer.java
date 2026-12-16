package com.yeogong.demo.genre;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class GenreInitializer implements ApplicationRunner {

    private final GenreRepository genreRepository;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        for (GenreType type : GenreType.values()) {
            genreRepository.findByGenreType(type)
                    .orElseGet(() -> genreRepository.save(GenreEntity.of(type)));
        }
    }
}
