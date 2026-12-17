import java.io.BufferedReader;
import java.io.InputStreamReader;

/**
 * 读入一行一个十六进制码位，输出 "码位 是否默认表情显示 JDK是否认识该字符"。
 * 用 JDK 21 自带的 Unicode 表（Character.isEmojiPresentation），免去额外下载 emoji-data.txt。
 * 运行：java EmojiProps.java < codepoints.txt
 */
public class EmojiProps {
    public static void main(String[] args) throws Exception {
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
        String line;
        StringBuilder out = new StringBuilder();
        while ((line = in.readLine()) != null) {
            line = line.trim();
            if (line.isEmpty()) continue;
            int cp = Integer.parseInt(line, 16);
            out.append(line).append(' ')
               .append(Character.isEmojiPresentation(cp) ? 1 : 0).append(' ')
               .append(Character.isDefined(cp) ? 1 : 0).append('\n');
        }
        System.out.print(out);
    }
}
