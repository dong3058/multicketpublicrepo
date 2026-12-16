package com.yeogong.demo.util.annotation;

import com.yeogong.demo.util.ContentType;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface IsWriter {
    ContentType provideContentType();
}
