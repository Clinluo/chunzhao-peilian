package com.peilian.user.internal.config;

import com.peilian.user.api.RateLimitScene;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RateLimitPropertiesTest {

    @Test
    void defaultsFallBackToSceneEnumValues() {
        RateLimitProperties properties = new RateLimitProperties();

        assertTrue(properties.isEnabled());
        assertEquals(20, properties.limitOf(RateLimitScene.INTERVIEW_CREATE));
        assertEquals(60, properties.windowSecondsOf(RateLimitScene.INTERVIEW_CREATE));
        assertEquals(20, properties.limitOf(RateLimitScene.DIAGNOSIS_CREATE));
        assertEquals(10, properties.limitOf(RateLimitScene.RESUME_UPLOAD));
    }

    @Test
    void sceneConfigOverridesDefaults() {
        RateLimitProperties properties = new RateLimitProperties();
        RateLimitProperties.SceneConfig config = new RateLimitProperties.SceneConfig();
        config.setLimit(3);
        config.setWindowSeconds(2);
        properties.getScenes().put(RateLimitScene.INTERVIEW_CREATE.code(), config);

        assertEquals(3, properties.limitOf(RateLimitScene.INTERVIEW_CREATE));
        assertEquals(2, properties.windowSecondsOf(RateLimitScene.INTERVIEW_CREATE));
        // 未配置的场景不受影响
        assertEquals(20, properties.limitOf(RateLimitScene.DIAGNOSIS_CREATE));
        assertEquals(60, properties.windowSecondsOf(RateLimitScene.DIAGNOSIS_CREATE));
    }

    @Test
    void zeroOrNegativeLimitMeansUnlimited() {
        RateLimitProperties properties = new RateLimitProperties();
        RateLimitProperties.SceneConfig config = new RateLimitProperties.SceneConfig();
        config.setLimit(0);
        properties.getScenes().put(RateLimitScene.DIAGNOSIS_CREATE.code(), config);

        assertEquals(0, properties.limitOf(RateLimitScene.DIAGNOSIS_CREATE));
    }

    @Test
    void invalidWindowSecondsFallsBackToDefault() {
        RateLimitProperties properties = new RateLimitProperties();
        RateLimitProperties.SceneConfig config = new RateLimitProperties.SceneConfig();
        config.setLimit(5);
        config.setWindowSeconds(0);
        properties.getScenes().put(RateLimitScene.RESUME_UPLOAD.code(), config);

        assertEquals(5, properties.limitOf(RateLimitScene.RESUME_UPLOAD));
        assertEquals(60, properties.windowSecondsOf(RateLimitScene.RESUME_UPLOAD));
    }

    @Test
    void enabledCanBeSwitchedOff() {
        RateLimitProperties properties = new RateLimitProperties();
        properties.setEnabled(false);
        assertFalse(properties.isEnabled());
    }
}
