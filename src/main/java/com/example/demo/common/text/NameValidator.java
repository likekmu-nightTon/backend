package com.example.demo.common.text;

import java.util.regex.Pattern;

/** 일정명과 저축 목표명에 공통으로 적용하는 공백 검증. */
public final class NameValidator {

    // 유니코드 공백, 서식 문자(U+200B, U+FEFF 등), 한글 채움 문자(U+3164).
    private static final Pattern BLANK = Pattern.compile("[\\p{javaWhitespace}\\p{IsWhite_Space}\\p{Cf}\\u3164]*");

    private NameValidator() {
    }

    public static boolean isBlank(String name) {
        // 조합 이모지 안의 연결 문자를 보존하기 위해 이름 전체가 비어 보이는지만 확인한다.
        return BLANK.matcher(name).matches();
    }
}
