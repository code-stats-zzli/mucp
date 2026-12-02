package com.omni.framework.mucp.spring;

import org.springframework.boot.context.properties.source.ConfigurationProperty;
import org.springframework.boot.context.properties.source.ConfigurationPropertyName;
import org.springframework.boot.context.properties.source.ConfigurationPropertySource;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.context.properties.source.IterableConfigurationPropertySource;
import org.springframework.boot.origin.OriginTrackedValue;
import org.springframework.core.env.Environment;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把 Environment 里的 {@code mucp.*} 还原成与 YAML 文件同构的 Map 树。
 *
 * <p>为什么不直接用 {@code @ConfigurationProperties} 绑定目录？因为底层驱动字段
 * 必须叫 {@code class}，而 JavaBean 的 {@code class} 属性只读，绑定器写不进去。
 * 这里按配置属性名逐级重建 Map/List，键名保持原样（不做驼峰转换），
 * 交给 {@code CatalogLoader} 用与文件完全相同的一套解析逻辑处理。</p>
 *
 * <p>优先级天然正确：{@link ConfigurationPropertySources#get(Environment)} 按
 * "高优先级在前"的顺序给出属性源，先写进去的值不会被后面的低优先级源覆盖。</p>
 */
public final class MucpPropertyTree {

    private MucpPropertyTree() {
    }

    public static Map<String, Object> collect(Environment environment, String prefix) {
        Map<String, Object> root = new LinkedHashMap<String, Object>();
        if (environment == null || prefix == null) {
            return root;
        }
        for (ConfigurationPropertySource source : ConfigurationPropertySources.get(environment)) {
            if (!(source instanceof IterableConfigurationPropertySource)) {
                continue;
            }
            IterableConfigurationPropertySource iterable = (IterableConfigurationPropertySource) source;
            for (ConfigurationPropertyName name : iterable) {
                if (name.getNumberOfElements() < 2) {
                    continue;
                }
                if (!prefix.equals(name.getElement(0, ConfigurationPropertyName.Form.ORIGINAL))) {
                    continue;
                }
                ConfigurationProperty property = source.getConfigurationProperty(name);
                if (property == null) {
                    continue;
                }
                insert(root, elements(name), unwrap(property.getValue()));
            }
        }
        return root;
    }

    /**
     * 属性名 → 路径。
     *
     * <p>注意：索引在不同配置源里可能是 {@code authStrategies[0].id}，
     * 也可能被拆成独立的一段 {@code authStrategies.0.id}，
     * 这里统一把"纯数字段"归并成上一段的下标，保证结果一定是 List。</p>
     */
    private static List<Element> elements(ConfigurationPropertyName name) {
        List<Element> elements = new ArrayList<Element>();
        for (int i = 1; i < name.getNumberOfElements(); i++) {
            Element element = Element.parse(name.getElement(i, ConfigurationPropertyName.Form.ORIGINAL));
            elements.add(element);
        }
        List<Element> merged = new ArrayList<Element>();
        for (Element element : elements) {
            if (element.index == null && !merged.isEmpty() && element.name.matches("\\d+")) {
                Element previous = merged.remove(merged.size() - 1);
                merged.add(new Element(previous.name, Integer.valueOf(element.name)));
            } else {
                merged.add(element);
            }
        }
        return merged;
    }

    /** 逐段构建容器；叶子已存在则保留（高优先级源先到）。 */
    @SuppressWarnings("unchecked")
    private static void insert(Map<String, Object> root, List<Element> path, Object value) {
        Object container = root;
        for (int i = 0; i < path.size(); i++) {
            Element element = path.get(i);
            boolean last = i == path.size() - 1;
            if (!(container instanceof Map)) {
                return;
            }
            Map<String, Object> map = (Map<String, Object>) container;
            if (element.index == null) {
                if (last) {
                    if (!map.containsKey(element.name)) {
                        map.put(element.name, value);
                    }
                    return;
                }
                Object child = map.get(element.name);
                if (child == null) {
                    // 非下标段永远是对象容器：列表只在"带下标的那一段"才创建
                    child = new LinkedHashMap<String, Object>();
                    map.put(element.name, child);
                }
                container = child;
                continue;
            }
            Object existing = map.get(element.name);
            List<Object> list;
            if (existing instanceof List) {
                list = (List<Object>) existing;
            } else {
                list = new ArrayList<Object>();
                map.put(element.name, list);
            }
            while (list.size() <= element.index) {
                list.add(null);
            }
            if (last) {
                if (list.get(element.index) == null) {
                    list.set(element.index, value);
                }
                return;
            }
            Object child = list.get(element.index);
            if (child == null) {
                child = path.get(i + 1).index == null
                        ? new LinkedHashMap<String, Object>() : new ArrayList<Object>();
                list.set(element.index, child);
            }
            container = child;
        }
    }

    private static Object unwrap(Object value) {
        if (value instanceof OriginTrackedValue) {
            return ((OriginTrackedValue) value).getValue();
        }
        return value;
    }

    /** 属性名的一段：{@code mucp-drivers[0]} → name=mucp-drivers, index=0。 */
    private static final class Element {
        private final String name;
        private final Integer index;

        private Element(String name, Integer index) {
            this.name = name;
            this.index = index;
        }

        static Element parse(String raw) {
            int bracket = raw.indexOf('[');
            if (bracket < 0) {
                return new Element(raw, null);
            }
            int close = raw.indexOf(']', bracket);
            String digits = close < 0 ? raw.substring(bracket + 1) : raw.substring(bracket + 1, close);
            try {
                return new Element(raw.substring(0, bracket), Integer.valueOf(digits.trim()));
            } catch (NumberFormatException e) {
                return new Element(raw, null);
            }
        }
    }
}
