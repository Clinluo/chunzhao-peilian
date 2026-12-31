package com.peilian.common;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JsonUtilsTest {

    record Item(String name, int score) {
    }

    @Test
    void toJson_andFromJson_roundTrip() {
        Item item = new Item("redis", 90);
        String json = JsonUtils.toJson(item);

        assertThat(json).isEqualTo("{\"name\":\"redis\",\"score\":90}");
        assertThat(JsonUtils.fromJson(json, Item.class)).isEqualTo(item);
    }

    @Test
    void toJson_nullIsLiteralNull() {
        assertThat(JsonUtils.toJson(null)).isEqualTo("null");
    }

    @Test
    void fromJson_ignoresUnknownProperties() {
        Item item = JsonUtils.fromJson("{\"name\":\"mq\",\"score\":1,\"extra\":true}", Item.class);
        assertThat(item).isEqualTo(new Item("mq", 1));
    }

    @Test
    void fromJson_genericTypeReference() {
        Map<String, Object> map = JsonUtils.fromJson("{\"a\":1,\"b\":\"x\"}",
                new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {
                });
        assertThat(map).containsEntry("a", 1).containsEntry("b", "x");
    }

    @Test
    void readTree_parsesAndRejectsBrokenJson() {
        assertThat(JsonUtils.readTree("{\"a\":[1,2]}").get("a").size()).isEqualTo(2);
        assertThatThrownBy(() -> JsonUtils.readTree("{broken"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("JSON 解析失败");
    }

    @Test
    void emptyOrInvalidInput_throwsIllegalArgument() {
        assertThatThrownBy(() -> JsonUtils.fromJson(" ", Item.class)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> JsonUtils.fromJson("{bad", Item.class))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("JSON 反序列化失败");
    }
}
