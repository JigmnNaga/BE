package com.jigmnnaga.global.util;

import java.security.SecureRandom;
import java.util.Locale;
import org.springframework.stereotype.Component;

@Component
public class InviteCodeGenerator {

    // 직접 입력하기 쉽도록 대문자·숫자만 사용하고, 헷갈리는 0/O, 1/I는 제외한다.
    private static final String CHARACTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int CODE_LENGTH = 8;

    private final SecureRandom random = new SecureRandom();

    public String generate() {
        StringBuilder code = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            code.append(CHARACTERS.charAt(random.nextInt(CHARACTERS.length())));
        }
        return code.toString();
    }

    /**
     * 사용자가 입력한 초대 코드를 비교 가능한 형태로 맞춘다. (공백 제거, 대문자 변환)
     * 소문자가 섞여 발급된 기존 코드도 DB 비교 규칙(대소문자 무시)으로 그대로 조회된다.
     */
    public static String normalize(String inviteCode) {
        return inviteCode == null ? null : inviteCode.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }
}
