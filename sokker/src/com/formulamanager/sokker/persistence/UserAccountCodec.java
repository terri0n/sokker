package com.formulamanager.sokker.persistence;

import java.util.ArrayList;
import java.util.List;

/**
 * Compatibility codec for the historical positional Usuario format.
 *
 * The database stores every known account value in its own named column and
 * stores future trailing values in an ordered extension relation. This codec
 * is used only while the current Usuario object still exposes its old payload
 * constructor/serializer.
 */
final class UserAccountCodec {
    static final String[] COLUMN_NAMES = {
        "password", "sokker_login", "club_tid", "national_team_tid", "default_tid",
        "club_name", "national_team_name", "club_round", "national_team_round",
        "failed_attempts", "ntdb_enabled", "locale", "country_id", "numbers",
        "receive_ntdb", "legacy_official_percentage", "legacy_friendly_percentage",
        "factor_age", "factor_skill", "factor_talent", "factor_residual", "factor_formation",
        "factor_speed", "factor_technique", "factor_passes", "factor_goalkeeping",
        "factor_defense", "factor_creation", "factor_scoring",
        "sum_gk_speed", "sum_def_speed", "sum_mid_speed", "sum_att_speed",
        "sum_gk_technique", "sum_def_technique", "sum_mid_technique", "sum_att_technique",
        "sum_gk_passes", "sum_def_passes", "sum_mid_passes", "sum_att_passes",
        "sum_gk_goalkeeping", "sum_def_goalkeeping", "sum_mid_goalkeeping", "sum_att_goalkeeping",
        "sum_gk_defense", "sum_def_defense", "sum_mid_defense", "sum_att_defense",
        "sum_gk_creation", "sum_def_creation", "sum_mid_creation", "sum_att_creation",
        "sum_gk_scoring", "sum_def_scoring", "sum_mid_scoring", "sum_att_scoring",
        "show_salary", "show_experience", "show_tactical_discipline", "show_teamwork",
        "show_height", "show_weight", "show_bmi", "show_bench", "show_skill_sum",
        "obsolete_plaintext_password", "factor_age_speed", "obsolete_auto_update_credential"
    };

    static final class AccountData {
        final String[] values = new String[70];
        int fieldCount;
        boolean sentinelPresent;
        final List<String> extensions = new ArrayList<String>();

        List<String> toFields(String login) {
            List<String> fields = new ArrayList<String>();
            for (int i = 0; i < fieldCount; i++)
                fields.add(i == 0 ? login : (values[i] == null ? "" : values[i]));
            fields.addAll(extensions);
            if (sentinelPresent) fields.add("*");
            return java.util.Collections.unmodifiableList(fields);
        }

        String toLegacyPayload(String login) {
            List<String> fields = new ArrayList<String>();
            for (int i = 0; i < fieldCount; i++) {
                fields.add(i == 0 ? login : (values[i] == null ? "" : values[i]));
            }
            fields.addAll(extensions);
            if (sentinelPresent) fields.add("*");
            return String.join(",", fields);
        }
    }

    private UserAccountCodec() {}

    static AccountData parse(String serialized, String expectedLogin) {
        if (serialized == null) throw new IllegalArgumentException("Serialized Usuario is null");
        return parseFields(java.util.Arrays.asList(serialized.split(",", -1)), expectedLogin);
    }

    static AccountData parseFields(List<String> fields, String expectedLogin) {
        if (fields == null) throw new IllegalArgumentException("Usuario fields are null");
        int sentinel = -1;
        for (int i = 0; i < fields.size(); i++) {
            if ("*".equals(fields.get(i))) { sentinel = i; break; }
        }
        int end = sentinel >= 0 ? sentinel : fields.size();
        if (end < 1) throw new IllegalArgumentException("Serialized Usuario has no login field");
        AccountData data = new AccountData();
        data.fieldCount = Math.min(70, end);
        data.sentinelPresent = sentinel >= 0;
        for (int i = 0; i < data.fieldCount; i++) data.values[i] = fields.get(i);
        if (expectedLogin != null && !expectedLogin.equalsIgnoreCase(data.values[0]))
            throw new IllegalArgumentException("Serialized Usuario login does not match app_user.login");
        // These obsolete credential slots are never persisted again.
        if (data.fieldCount > 67) data.values[67] = "";
        if (data.fieldCount > 69) data.values[69] = "";
        for (int i = 70; i < end; i++) data.extensions.add(fields.get(i));
        return data;
    }
}
