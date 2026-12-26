package com.bobo.desktop;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** ZH/EN strings loaded from the same Android string resources bundled into the desktop jar. */
public final class Strings {

    private static final Map<String, String> EN = new HashMap<>();
    private static final Map<String, String> ZH = new HashMap<>();
    /** Session-only language (never persisted); null means follow system. */
    private static volatile String language = null;

    static {
        load("/strings/en.xml", EN);
        load("/strings/zh.xml", ZH);
    }

    private Strings() {
    }

    private static String systemLanguage() {
        String lang = Locale.getDefault().getLanguage();
        return lang != null && lang.toLowerCase(Locale.US).startsWith("zh") ? "zh" : "en";
    }

    private static void load(String path, Map<String, String> target) {
        try (InputStream in = Strings.class.getResourceAsStream(path)) {
            if (in == null) {
                System.err.println("Missing string resource: " + path);
                return;
            }
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            Document doc = f.newDocumentBuilder().parse(in);
            NodeList nodes = doc.getElementsByTagName("string");
            for (int i = 0; i < nodes.getLength(); i++) {
                Element e = (Element) nodes.item(i);
                String name = e.getAttribute("name");
                if (!name.isEmpty()) {
                    String text = e.getTextContent()
                            .replace("\\n", "\n")
                            .replace("\\t", "\t");
                    target.put(name, text);
                }
            }
        } catch (Exception e) {
            System.err.println("Failed to load strings " + path + ": " + e);
        }
    }

    public static boolean isZh() {
        String lang = language;
        if (lang == null) lang = systemLanguage();
        return "zh".equals(lang);
    }

    public static void setLanguage(String lang) {
        language = "zh".equals(lang) ? "zh" : "en";
    }

    public static String get(String key) {
        Map<String, String> map = isZh() ? ZH : EN;
        String s = map.get(key);
        if (s == null) {
            s = EN.get(key);
        }
        return s == null ? key : s;
    }

    public static String fmt(String key, Object... args) {
        try {
            return String.format(Locale.US, get(key), args);
        } catch (Exception e) {
            return get(key);
        }
    }

    public static String waveLabel(int waveform) {
        switch (Waveforms.clamp(waveform)) {
            case Waveforms.TRIANGLE:
                return get("wave_triangle");
            case Waveforms.SQUARE:
                return get("wave_square");
            case Waveforms.SAWTOOTH:
                return get("wave_sawtooth");
            case Waveforms.SINE:
            default:
                return get("wave_sine");
        }
    }

    public static String waveFullLabel(int waveform) {
        switch (Waveforms.clamp(waveform)) {
            case Waveforms.TRIANGLE:
                return get("wave_triangle_full");
            case Waveforms.SQUARE:
                return get("wave_square_full");
            case Waveforms.SAWTOOTH:
                return get("wave_sawtooth_full");
            case Waveforms.SINE:
            default:
                return get("wave_sine_full");
        }
    }

    public static String shapeLabel(int waveform) {
        switch (Waveforms.clamp(waveform)) {
            case Waveforms.TRIANGLE:
                return get("scope_rec_triangle");
            case Waveforms.SQUARE:
                return get("scope_rec_square");
            case Waveforms.SAWTOOTH:
                return get("scope_rec_sawtooth");
            case Waveforms.SINE:
            default:
                return get("scope_rec_sine");
        }
    }
}
