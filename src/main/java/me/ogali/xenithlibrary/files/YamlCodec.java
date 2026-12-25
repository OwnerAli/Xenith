package me.ogali.xenithlibrary.files;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.AbstractConstruct;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;
import org.yaml.snakeyaml.representer.Representer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Converts between YAML text and maps that hold only plain values
 * (strings, numbers, booleans, lists and maps).
 */
final class YamlCodec {

    private YamlCodec() {
    }

    static Map<String, Object> parse(String text) {
        LoaderOptions options = new LoaderOptions();
        options.setCodePointLimit(Integer.MAX_VALUE);
        // Tags are let through only so that PlainConstructor can read them as plain values.
        options.setTagInspector(_ -> true);

        Object root = new Yaml(new PlainConstructor(options)).load(text);
        if (root == null) return new LinkedHashMap<>();
        if (!(root instanceof Map<?, ?> map)) {
            throw new YAMLException("Expected a list of entries, found: " + root.getClass().getSimpleName());
        }
        return plainMap(map);
    }

    static String dump(Map<String, Object> entries) {
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setPrettyFlow(true);
        options.setIndent(2);
        return new Yaml(new SafeConstructor(new LoaderOptions()), new Representer(options), options).dump(entries);
    }

    /**
     * Deep-copies a value into plain types. The copy shares nothing with the
     * original, so another thread can write it while the original changes.
     */
    static Object plain(Object value) {
        return switch (value) {
            case null -> null;
            case Map<?, ?> map -> plainMap(map);
            case Collection<?> collection -> {
                List<Object> copy = new ArrayList<>(collection.size());
                collection.forEach(element -> copy.add(plain(element)));
                yield copy;
            }
            case Object[] array -> plain(Arrays.asList(array));
            case Enum<?> constant -> constant.name();
            case String _, Number _, Boolean _ -> value;
            default -> value.toString();
        };
    }

    static Map<String, Object> plainMap(Map<?, ?> map) {
        Map<String, Object> copy = new LinkedHashMap<>();
        map.forEach((key, value) -> copy.put(String.valueOf(key), plain(value)));
        return copy;
    }

    /**
     * Older versions wrote enums as "!!some.java.Type 'VALUE'". Reads any such
     * tagged value as the plain value behind the tag and never creates the named class.
     */
    private static final class PlainConstructor extends SafeConstructor {
        PlainConstructor(LoaderOptions options) {
            super(options);
            this.yamlConstructors.put(null, new AbstractConstruct() {
                @Override
                public Object construct(Node node) {
                    return switch (node) {
                        case ScalarNode scalar -> scalar.getValue();
                        case SequenceNode sequence -> constructSequence(sequence);
                        case MappingNode mapping -> constructMapping(mapping);
                        default -> throw new YAMLException("Unsupported value " + node.getStartMark());
                    };
                }
            });
        }
    }
}
