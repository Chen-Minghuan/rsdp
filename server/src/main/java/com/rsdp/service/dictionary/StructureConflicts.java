package com.rsdp.service.dictionary;

import java.util.List;
import java.util.Set;

/** 同一部件的互斥结构。只比较确定互斥的编码，形态、材质和不同部件允许并存。 */
final class StructureConflicts {
    private StructureConflicts() {}

    private static final List<Set<String>> SUPPORTS = List.of(
        Set.of("DT-四直腿", "DT-双侧板脚", "DT-双柱底座", "DT-三脚底座", "DT-中央柱底座"),
        Set.of("TB-四直腿", "TB-双侧板脚", "TB-三脚底座", "TB-中央柱底座"),
        Set.of("FS-单点悬挂", "FS-双点悬挂"),
        Set.of("FS-四直腿", "FS-闭合侧框", "FS-板式侧脚", "FS-外撇腿"),
        Set.of("FS-三脚支撑", "FS-四直腿", "FS-闭合侧框", "FS-板式侧脚"),
        Set.of("BS-悬臂架", "BS-闭合侧框", "BS-四直腿"),
        Set.of("BS-悬臂架", "BS-四脚底座"),
        Set.of("BS-四直腿", "BS-闭合侧框", "BS-外撇腿"),
        Set.of("OF-双柱底座", "OF-中央柱底座")
    );

    static boolean ambiguous(String dim, List<String> codes) {
        for (int i = 0; i < codes.size(); i++) {
            for (int j = i + 1; j < codes.size(); j++) {
                if (incompatible(dim, codes.get(i), codes.get(j))) return true;
            }
        }
        return false;
    }

    static boolean incompatible(String dim, String a, String b) {
        if (a.equals(b)) return false;
        return switch (dim) {
            case "A" -> pair(a, b, "MT-二折垫", "MT-三折");
            case "B" -> pair(a, b, "FS-连体座背", "FS-悬空靠背")
                || pair(a, b, "SF-座背一体", "SF-悬空靠背")
                || pair(a, b, "FS-板面壳体靠背", "FS-张拉靠背")
                || pair(a, b, "FS-薄壳背", "FS-张拉靠背");
            case "C" -> (a.equals("FS-无扶手") && b.contains("扶手"))
                || (b.equals("FS-无扶手") && a.contains("扶手"))
                || pair(a, b, "SF-无扶手", "SF-可调扶手");
            case "D" -> SUPPORTS.stream().anyMatch(group -> group.contains(a) && group.contains(b))
                || pair(a, b, "DT-四直腿", "DT-开孔板脚")
                || pair(a, b, "DT-四直腿", "DT-弧板桌脚")
                || pair(a, b, "TB-四直腿", "TB-弧板桌脚");
            default -> false;
        };
    }

    private static boolean pair(String a, String b, String first, String second) {
        return (a.equals(first) && b.equals(second)) || (a.equals(second) && b.equals(first));
    }
}
