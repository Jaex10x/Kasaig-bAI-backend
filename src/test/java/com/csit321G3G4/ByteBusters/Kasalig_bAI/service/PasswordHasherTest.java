package com.csit321G3G4.ByteBusters.Kasalig_bAI.service;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class PasswordHasherTest {

    @Test
    void acceptsPasswordWithUpperLowerAndNumber() {
        assertNull(PasswordHasher.problemWith("Kasalig2026"));
    }

    @Test
    void rejectsShortPassword() {
        assertNotNull(PasswordHasher.problemWith("Ab1"));
    }

    @Test
    void rejectsPasswordMissingACharacterKind() {
        assertNotNull(PasswordHasher.problemWith("kasalig2026"), "no uppercase");
        assertNotNull(PasswordHasher.problemWith("KASALIG2026"), "no lowercase");
        assertNotNull(PasswordHasher.problemWith("KasaligBai"), "no number");
    }

    @Test
    void rejectsNullAndTooLong() {
        assertNull(PasswordHasher.problemWith("Aa1" + "x".repeat(69)));
        assertNotNull(PasswordHasher.problemWith(null));
        assertNotNull(PasswordHasher.problemWith("Aa1" + "x".repeat(70)));
    }
}
