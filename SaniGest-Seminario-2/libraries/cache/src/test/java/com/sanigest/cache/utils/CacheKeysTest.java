package com.sanigest.cache.utils;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CacheKeysTest {

    @Test
    void hashIsStableAndSeparatesTheParts() {
        assertThat(CacheKeys.hash("a", "b")).isEqualTo(CacheKeys.hash("a", "b")).hasSize(64);
        assertThat(CacheKeys.hash("ab", "c")).isNotEqualTo(CacheKeys.hash("a", "bc"));
    }
}
