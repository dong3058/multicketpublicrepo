package com.yeogong.demo.performance.overseas.domain;

public enum ArtsTheatreGenre {
    CHILDRENS_THEATRE("KnvZfZ7v7na"),
    CIRCUS_AND_SPECIALTY_ACTS("KnvZfZ7v7n1"),
    CLASSICAL("KnvZfZ7v7nJ"),
    COMEDY("KnvZfZ7vAe1"),
    CULTURAL("KnvZfZ7v7nE"),
    DANCE("KnvZfZ7v7nI"),
    ESPECTACULO("KnvZfZ7v7nt"),
    FASHION("KnvZfZ7v7nn"),
    FINE_ART("KnvZfZ7v7nl"),
    MAGIC_AND_ILLUSION("KnvZfZ7v7lv"),
    MISCELLANEOUS("KnvZfZ7v7le"),
    MISCELLANEOUS_THEATRE("KnvZfZ7v7ld"),
    MULTIMEDIA("KnvZfZ7v7l7"),
    MUSIC("KnvZfZ7v7lA"),
    OPERA("KnvZfZ7v7lk"),
    PERFORMANCE_ART("KnvZfZ7v7l6"),
    PUPPETRY("KnvZfZ7v7lF"),
    SPECTACULAR("KnvZfZ7v7la"),
    THEATRE("KnvZfZ7v7l1"),
    VARIETY("KnvZfZ7v7lJ");

    private final String id;

    ArtsTheatreGenre(String id) {
        this.id = id;
    }

    public String getId() {
        return id;
    }
}
