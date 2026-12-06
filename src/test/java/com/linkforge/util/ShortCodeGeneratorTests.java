package com.linkforge.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ShortCodeGeneratorTests {

    @Test
    void repeatedlyGeneratesSevenBase62Characters() {
        ShortCodeGenerator generator = new ShortCodeGenerator();

        for (int sample = 0; sample < 100; sample++) {
            assertThat(generator.generate()).hasSize(7).matches("[0-9A-Za-z]+");
        }
    }
}
