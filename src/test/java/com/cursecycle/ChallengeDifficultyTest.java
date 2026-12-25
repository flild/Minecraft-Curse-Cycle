package com.cursecycle;

import com.cursecycle.challenge.ChallengeDifficulty;
import com.cursecycle.challenge.ChallengeRegistry;
import com.cursecycle.challenge.ModChallenges;
import com.google.gson.JsonParser;
import net.minecraft.util.Formatting;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChallengeDifficultyTest {
    @BeforeEach
    void registerChallenges() {
        ChallengeRegistry.clear();
        ModChallenges.registerAll();
    }

    @Test
    void catastropheHasItsOwnLocalizedCategoryAndColor() {
        assertEquals("text.cursecycle.difficulty.catastrophe", ChallengeDifficulty.CATASTROPHE.getTranslationKey());
        assertEquals("Катаклизм", ChallengeDifficulty.CATASTROPHE.getDisplayName());
        assertEquals(Formatting.DARK_PURPLE, ChallengeDifficulty.CATASTROPHE.getColor());
        assertEquals(4, ChallengeDifficulty.CATASTROPHE.getLevel());
    }

    @Test
    void catastrophesAreRegisteredWithCatastropheDifficulty() {
        var blackHole = ChallengeRegistry.get("black_hole");
        var meteorShower = ChallengeRegistry.get("meteor_shower");
        var earthquake = ChallengeRegistry.get("earthquake");

        assertNotNull(blackHole);
        assertNotNull(meteorShower);
        assertNotNull(earthquake);
        assertEquals(ChallengeDifficulty.CATASTROPHE, blackHole.getDifficulty());
        assertEquals(ChallengeDifficulty.CATASTROPHE, meteorShower.getDifficulty());
        assertEquals(ChallengeDifficulty.CATASTROPHE, earthquake.getDifficulty());
        assertEquals(3, ChallengeRegistry.getEnabledByDifficulty(ChallengeDifficulty.CATASTROPHE).size());
    }

    @Test
    void catastropheHasRussianAndEnglishTranslations() throws Exception {
        for (String locale : new String[]{"ru_ru", "en_us"}) {
            var resource = getClass().getClassLoader().getResourceAsStream("assets/cursecycle/lang/" + locale + ".json");
            assertNotNull(resource, locale);
            try (var reader = new InputStreamReader(resource, StandardCharsets.UTF_8)) {
                var translations = JsonParser.parseReader(reader).getAsJsonObject();
                assertTrue(translations.has(ChallengeDifficulty.CATASTROPHE.getTranslationKey()), locale);
                assertEquals(locale.equals("ru_ru") ? "Катаклизм" : "Catastrophe",
                        translations.get(ChallengeDifficulty.CATASTROPHE.getTranslationKey()).getAsString());
            }
        }
    }
}
