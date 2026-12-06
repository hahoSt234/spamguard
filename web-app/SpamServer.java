import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import weka.classifiers.Classifier;
import weka.core.DenseInstance;
import weka.core.Instance;
import weka.core.Instances;
import weka.core.SerializationHelper;

import java.awt.Desktop;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Small local web server that runs the Weka model and serves index.html.
 *   GET  /          -> the web interface (index.html in this folder)
 *   GET  /info      -> model structure (words and characters it looks for)
 *   POST /predict   -> email text in, prediction JSON out
 */
public class SpamServer {

    static Classifier model;
    static Instances header;

    public static void main(String[] args) throws Exception {
        File modelFile = new File("spam_smo.model");
        if (!modelFile.exists()) modelFile = new File("..", "spam_smo.model");   // shared model in the parent folder
        System.out.println("Loading model: " + modelFile.getCanonicalPath());
        Object[] objs = SerializationHelper.readAll(modelFile.getPath());
        model = (Classifier) objs[0];
        if (objs.length > 1 && objs[1] instanceof Instances) {
            header = new Instances((Instances) objs[1], 0);
        } else {
            throw new IllegalStateException("spam_smo.model has no header. Save it again from Weka Explorer (Result list -> Save model).");
        }
        if (header.classIndex() < 0) header.setClassIndex(header.numAttributes() - 1);

        HttpServer server = null;
        int port;
        String envPort = System.getenv("PORT");
        if (envPort != null && !envPort.isEmpty()) {
            // cloud hosting (e.g. Railway): listen on all interfaces, on the port the host gives us
            port = Integer.parseInt(envPort.trim());
            server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 0);
        } else {
            // local run: first free port from 8080, only reachable from this computer
            for (port = 8080; port < 8100; port++) {
                try {
                    server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
                    break;
                } catch (BindException ignored) { }
            }
            if (server == null) throw new IllegalStateException("No free port between 8080 and 8099");
        }

        server.createContext("/", SpamServer::handleIndex);
        server.createContext("/assets/", SpamServer::handleAsset);
        server.createContext("/info", SpamServer::handleInfo);
        server.createContext("/predict", SpamServer::handlePredict);
        server.start();

        String url = "http://localhost:" + port;
        System.out.println("============================================");
        System.out.println(" SpamGuard is running:  " + url);
        System.out.println(" Keep this window open. Close it to stop.");
        System.out.println("============================================");
        if (envPort == null) {
            try {
                if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(new URI(url));
            } catch (Exception e) {
                System.out.println("Open this address in your browser: " + url);
            }
        }
    }

    // ------------------------------------------------------------------ handlers
    static void handleIndex(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        if (!path.equals("/") && !path.equals("/index.html")) {
            send(ex, 404, "text/plain", "Not found");
            return;
        }
        File f = new File("index.html");
        if (!f.exists()) {
            send(ex, 500, "text/plain", "index.html is missing from the app folder");
            return;
        }
        send(ex, 200, "text/html; charset=utf-8", new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
    }

    // serves images (logo) that sit next to index.html, e.g. /assets/logo-mark.png
    static void handleAsset(HttpExchange ex) throws IOException {
        String name = ex.getRequestURI().getPath().substring("/assets/".length());
        File f = new File(name);
        if (!name.matches("[A-Za-z0-9_\\-]+\\.(png|jpg|jpeg|svg|ico)") || !f.isFile()) {
            send(ex, 404, "text/plain", "Not found");
            return;
        }
        String type = name.endsWith(".svg") ? "image/svg+xml" : name.endsWith(".ico") ? "image/x-icon"
                    : name.endsWith(".png") ? "image/png" : "image/jpeg";
        byte[] bytes = Files.readAllBytes(f.toPath());
        ex.getResponseHeaders().set("Content-Type", type);
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
    }

    static void handleInfo(HttpExchange ex) throws IOException {
        StringBuilder words = new StringBuilder(), chars = new StringBuilder(), classes = new StringBuilder();
        for (int i = 0; i < header.numAttributes(); i++) {
            if (i == header.classIndex()) continue;
            String n = cleanName(header.attribute(i).name());
            if (n.startsWith("word_freq_")) {
                if (words.length() > 0) words.append(',');
                words.append(json(n.substring(10)));
            } else if (n.startsWith("char_freq_")) {
                if (chars.length() > 0) chars.append(',');
                chars.append(json(n.substring(10)));
            }
        }
        for (int i = 0; i < header.classAttribute().numValues(); i++) {
            if (i > 0) classes.append(',');
            classes.append(json(header.classAttribute().value(i)));
        }
        String body = "{\"attributes\":" + (header.numAttributes() - 1)
                + ",\"words\":[" + words + "],\"chars\":[" + chars + "],\"classes\":[" + classes + "]}";
        send(ex, 200, "application/json; charset=utf-8", body);
    }

    static void handlePredict(HttpExchange ex) throws IOException {
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            send(ex, 405, "text/plain", "Use POST");
            return;
        }
        String text;
        try (InputStream in = ex.getRequestBody()) {
            text = new String(readAll(in), StandardCharsets.UTF_8);
        }
        if (text.length() > 50000) {
            send(ex, 413, "application/json; charset=utf-8", "{\"error\":\"Email is too long (max 50,000 characters)\"}");
            return;
        }
        try {
            List<String> unknown = new ArrayList<>();
            double[] vals = computeFeatures(text, header, unknown);
            Instance inst = new DenseInstance(1.0, vals);
            inst.setDataset(header);

            double pred;
            double[] dist;
            synchronized (model) {
                pred = model.classifyInstance(inst);
                dist = model.distributionForInstance(inst);
            }
            String label = header.classAttribute().value((int) pred);
            String low = label.toLowerCase();
            boolean spam = label.equals("1") || (low.contains("spam") && !low.contains("not") && !low.contains("non"));
            double conf = dist[(int) pred];
            boolean calibrated = conf > 0.0 && conf < 1.0;

            StringBuilder feats = new StringBuilder();
            for (int i = 0; i < header.numAttributes(); i++) {
                if (i == header.classIndex() || Double.isNaN(vals[i])) continue;
                if (feats.length() > 0) feats.append(',');
                feats.append("{\"name\":").append(json(cleanName(header.attribute(i).name())))
                     .append(",\"value\":").append(String.format(java.util.Locale.US, "%.4f", vals[i])).append('}');
            }
            String body = "{\"label\":" + json(label)
                    + ",\"spam\":" + spam
                    + ",\"confidence\":" + (calibrated ? String.format(java.util.Locale.US, "%.4f", conf) : "null")
                    + ",\"features\":[" + feats + "]"
                    + ",\"unknown\":" + unknown.size() + "}";
            send(ex, 200, "application/json; charset=utf-8", body);
        } catch (Exception e) {
            e.printStackTrace();
            send(ex, 500, "application/json; charset=utf-8", "{\"error\":" + json(String.valueOf(e.getMessage())) + "}");
        }
    }

    // ------------------------------------------------------------------ features (UCI Spambase definitions)
    static String cleanName(String raw) {
        // strip hidden characters such as a UTF-8 BOM ("ï»¿") left by a CSV header
        return raw.toLowerCase().replaceAll("^[^a-z0-9_]+", "").trim();
    }

    static double[] computeFeatures(String text, Instances header, List<String> unknown) {
        List<String> words = new ArrayList<>();
        for (String t : text.toLowerCase().split("[^a-z0-9]+")) if (!t.isEmpty()) words.add(t);

        int runs = 0, longest = 0, total = 0, cur = 0;
        for (int i = 0; i <= text.length(); i++) {
            boolean cap = i < text.length() && text.charAt(i) >= 'A' && text.charAt(i) <= 'Z';
            if (cap) cur++;
            else if (cur > 0) { runs++; total += cur; longest = Math.max(longest, cur); cur = 0; }
        }
        double avg = runs == 0 ? 1 : (double) total / runs;
        if (longest == 0) longest = 1;
        if (total == 0) total = 1;

        double[] vals = new double[header.numAttributes()];
        for (int i = 0; i < header.numAttributes(); i++) {
            if (i == header.classIndex()) { vals[i] = weka.core.Utils.missingValue(); continue; }
            String name = cleanName(header.attribute(i).name());
            if (name.startsWith("word_freq_")) {
                String w = name.substring(10);
                int c = 0;
                for (String t : words) if (t.equals(w)) c++;
                vals[i] = words.isEmpty() ? 0 : 100.0 * c / words.size();
            } else if (name.startsWith("char_freq_")) {
                String ch = name.substring(10);
                int c = 0, idx = 0;
                while (!ch.isEmpty() && (idx = text.indexOf(ch, idx)) >= 0) { c++; idx += ch.length(); }
                vals[i] = text.isEmpty() ? 0 : 100.0 * c / text.length();
            } else if (name.equals("capital_run_length_average")) {
                vals[i] = avg;
            } else if (name.equals("capital_run_length_longest")) {
                vals[i] = longest;
            } else if (name.equals("capital_run_length_total")) {
                vals[i] = total;
            } else {
                vals[i] = weka.core.Utils.missingValue();
                unknown.add(header.attribute(i).name());
            }
        }
        return vals;
    }

    // ------------------------------------------------------------------ helpers
    static byte[] readAll(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    static String json(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        return b.append('"').toString();
    }

    static void send(HttpExchange ex, int code, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(code, bytes.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
    }
}
