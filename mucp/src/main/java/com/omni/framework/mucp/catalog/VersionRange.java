package com.omni.framework.mucp.catalog;

import java.util.ArrayList;
import java.util.List;

/**
 * 版本段表达式：形如 {@code ">=8.0 <9.0"}、{@code ">=2012"}、{@code "*"}。
 *
 * <p>只用于"型号 + 版本 → 驱动类名"这一件事，取第一个匹配的版本段；
 * 版本号按点分段比较，非数字后缀忽略（{@code 8.0.36} 与 {@code 8.0} 视为同段）。
 * 解析不出时返回 {@link #any()}，绝不因版本字符串格式让启动失败。</p>
 */
public final class VersionRange {

    private static final VersionRange ANY =
            new VersionRange("*", new ArrayList<Constraint>());

    private final String expression;
    private final List<Constraint> constraints;

    private VersionRange(String expression, List<Constraint> constraints) {
        this.expression = expression;
        this.constraints = constraints;
    }

    public static VersionRange any() {
        return ANY;
    }

    public static VersionRange parse(String expression) {
        if (expression == null || expression.trim().isEmpty() || "*".equals(expression.trim())) {
            return ANY;
        }
        String text = expression.trim();
        List<Constraint> list = new ArrayList<Constraint>();
        for (String token : text.split("\\s+")) {
            if (token.isEmpty()) {
                continue;
            }
            String op = "=";
            int index = 0;
            if (token.startsWith(">=") || token.startsWith("<=")) {
                op = token.substring(0, 2);
                index = 2;
            } else if (token.startsWith(">") || token.startsWith("<") || token.startsWith("=")) {
                op = token.substring(0, 1);
                index = 1;
            }
            String value = token.substring(index).trim();
            if (!value.isEmpty()) {
                list.add(new Constraint(op, value));
            }
        }
        return list.isEmpty() ? ANY : new VersionRange(text, list);
    }

    public String expression() {
        return expression;
    }

    public boolean isAny() {
        return constraints.isEmpty();
    }

    /** 版本为空视为未知，仍按匹配处理，避免配置少写版本时选不到驱动。 */
    public boolean matches(String version) {
        if (constraints.isEmpty()) {
            return true;
        }
        if (version == null || version.trim().isEmpty()) {
            return true;
        }
        for (Constraint constraint : constraints) {
            if (!constraint.test(version.trim())) {
                return false;
            }
        }
        return true;
    }

    /** 逐段比较；缺失段按 0 处理。 */
    static int compare(String left, String right) {
        int[] a = segments(left);
        int[] b = segments(right);
        int length = Math.max(a.length, b.length);
        for (int i = 0; i < length; i++) {
            int x = i < a.length ? a[i] : 0;
            int y = i < b.length ? b[i] : 0;
            if (x != y) {
                return x < y ? -1 : 1;
            }
        }
        return 0;
    }

    private static int[] segments(String version) {
        String[] parts = version.split("[.\\-_/]");
        int[] result = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            int end = 0;
            while (end < part.length() && Character.isDigit(part.charAt(end))) {
                end++;
            }
            if (end == 0) {
                result[i] = 0;
            } else {
                try {
                    result[i] = Integer.parseInt(part.substring(0, end));
                } catch (NumberFormatException e) {
                    result[i] = 0;
                }
            }
        }
        return result;
    }

    private static final class Constraint {
        private final String op;
        private final String value;

        private Constraint(String op, String value) {
            this.op = op;
            this.value = value;
        }

        private boolean test(String version) {
            int compared = compare(version, value);
            if (">=".equals(op)) {
                return compared >= 0;
            }
            if (">".equals(op)) {
                return compared > 0;
            }
            if ("<=".equals(op)) {
                return compared <= 0;
            }
            if ("<".equals(op)) {
                return compared < 0;
            }
            return version.equals(value) || version.startsWith(value + ".");
        }
    }

    @Override
    public String toString() {
        return expression;
    }
}
