package com.yeogong.demo.genre;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "genre")
@Getter
@NoArgsConstructor
public class GenreEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(unique = true, nullable = false)
    private GenreType genreType;

    public static GenreEntity of(GenreType genreType) {
        GenreEntity entity = new GenreEntity();
        entity.genreType = genreType;
        return entity;
    }
}
