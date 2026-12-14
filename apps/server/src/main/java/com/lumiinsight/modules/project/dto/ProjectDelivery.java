package com.lumiinsight.modules.project.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProjectDelivery {
    /** lighting / appliance / personal_care */
    @Builder.Default
    private List<String> packs = new ArrayList<>(List.of("lighting"));
    /** 海外档：亚马逊 / Shopee */
    @Builder.Default
    private boolean overseas = false;

    public static ProjectDelivery defaults() {
        return ProjectDelivery.builder()
                .packs(new ArrayList<>(List.of("lighting")))
                .overseas(false)
                .build();
    }

    public ProjectDelivery normalized() {
        LinkedHashSet<String> cleaned = new LinkedHashSet<>();
        cleaned.add("lighting");
        if (packs != null) {
            for (String pack : packs) {
                if ("appliance".equals(pack) || "personal_care".equals(pack) || "lighting".equals(pack)) {
                    cleaned.add(pack);
                }
            }
        }
        return ProjectDelivery.builder()
                .packs(new ArrayList<>(cleaned))
                .overseas(overseas)
                .build();
    }

    public boolean allowsPackCode(String code) {
        ProjectDelivery n = normalized();
        return code != null && n.getPacks().contains(code);
    }
}
