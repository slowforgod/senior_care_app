// Reference side of scripts/kotlin-regex-diff.ts: runs each pattern with java.util.regex (what Kotlin Regex is on
// Android/JVM) over each text and prints every match span. Input files hold one base64 UTF-8 string per line.
//   java scripts/RegexDiff.java patterns.b64 texts.b64 > java.out

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class RegexDiff {
    static List<String> read(String path) throws Exception {
        return Files.readAllLines(Path.of(path)).stream()
            .map(l -> new String(Base64.getDecoder().decode(l), StandardCharsets.UTF_8)).toList();
    }

    public static void main(String[] args) throws Exception {
        List<String> patterns = read(args[0]);
        List<String> texts = read(args[1]);
        StringBuilder out = new StringBuilder();
        for (int p = 0; p < patterns.size(); p++) {
            Pattern re = Pattern.compile(patterns.get(p));
            for (int t = 0; t < texts.size(); t++) {
                Matcher m = re.matcher(texts.get(t));
                StringBuilder spans = new StringBuilder();
                while (m.find()) spans.append(m.start()).append('-').append(m.end()).append(' ');
                if (spans.length() > 0) out.append(p).append(' ').append(t).append(' ').append(spans.toString().trim()).append('\n');
            }
        }
        System.out.print(out);
    }
}
