package com.vhgintelligence.auth.identity;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/** Canonical TENANT role names (D33): trim + Locale.ROOT uppercase, 1-100 characters. */
public final class TenantRoleNames {

    public static final String TENANT_ADMIN = "TENANT_ADMIN";
    public static final int MAX_LENGTH = 100;

    private TenantRoleNames() {
    }

    public static String canonical(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Role name is required");
        }
        String canonical = value.trim().toUpperCase(Locale.ROOT);
        if (canonical.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("Role name must be at most 100 characters");
        }
        return canonical;
    }

    /** Canonical distinct sorted role names; an absent list or blank entry is invalid. */
    public static List<String> canonicalRequired(Collection<String> values) {
        if (values == null || values.isEmpty()) {
            throw new IllegalArgumentException("At least one role is required");
        }
        return canonical(values);
    }

    /** Canonical distinct sorted role names; an empty list clears roles, a blank entry is invalid. */
    public static List<String> canonicalAllowEmpty(Collection<String> values) {
        if (values == null) {
            throw new IllegalArgumentException("roleNames is required");
        }
        return canonical(values);
    }

    private static List<String> canonical(Collection<String> values) {
        TreeSet<String> normalized = new TreeSet<>();
        for (String value : values) {
            normalized.add(canonical(value));
        }
        return List.copyOf(normalized);
    }
}
