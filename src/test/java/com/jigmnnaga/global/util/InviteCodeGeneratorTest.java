package com.jigmnnaga.global.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class InviteCodeGeneratorTest {

    private final InviteCodeGenerator generator = new InviteCodeGenerator();

    @RepeatedTest(50)
    @DisplayName("초대 코드는 헷갈리는 문자(0, O, 1, I)를 뺀 대문자·숫자 8자리로 생성된다")
    void generateUppercaseCode() {
        assertThat(generator.generate()).matches("[A-HJ-NP-Z2-9]{8}");
    }

    @Test
    @DisplayName("입력한 초대 코드는 공백을 제거하고 대문자로 정규화한다")
    void normalize() {
        assertThat(InviteCodeGenerator.normalize(" tpz7 sjnL\n")).isEqualTo("TPZ7SJNL");
        assertThat(InviteCodeGenerator.normalize(null)).isNull();
    }
}
