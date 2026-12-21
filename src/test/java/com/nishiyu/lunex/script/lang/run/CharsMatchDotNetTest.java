package com.nishiyu.lunex.script.lang.run;

import com.nishiyu.lunex.script.lang.DotNet;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** {@code char.IsDigit} などと {@code char.ToUpper}・{@code char.ToLower} が、65536 文字すべてで .NET 10 と同じ（PC-6h）。 */
class CharsMatchDotNetTest {

    @Test
    void everyCharacterIsTheSameAsDotNet() throws IOException {
        Assumptions.assumeTrue(DotNet.available(), "dotnet (.NET 10 SDK) がない");
        String cs = """
                using System;
                using System.Text;
                public static class Runner {
                    public static void Main() {
                        var sb = new StringBuilder();
                        for (int i = 0; i <= 0xFFFF; i++) {
                            char c = (char)i;
                            sb.Append(i.ToString("X4")).Append(' ');
                            foreach (bool b in new[] { char.IsDigit(c), char.IsLetter(c), char.IsLetterOrDigit(c), char.IsWhiteSpace(c), char.IsUpper(c), char.IsLower(c) }) sb.Append(b ? '1' : '0');
                            sb.Append(' ').Append(((int)char.ToUpper(c)).ToString("X4")).Append(' ').Append(((int)char.ToLower(c)).ToString("X4")).Append('\\n');
                        }
                        Console.Out.Write(sb.ToString());
                    }
                }
                """;
        var dir = DotNet.workDir("chars");
        DotNet.Result built = DotNet.build(dir, "Exe", Map.of("Program.cs", cs));
        assertTrue(built.ok(), () -> String.join("\n", built.errors()));
        DotNet.Result ran = DotNet.run(dir);
        assertTrue(ran.ok(), ran.output());
        String[] expected = ran.output().replace("\r\n", "\n").split("\n");
        assertEquals(65536, expected.length);
        List<String> wrong = new ArrayList<>();
        for (int i = 0; i <= 0xFFFF; i++) {
            char c = (char) i;
            StringBuilder sb = new StringBuilder(String.format("%04X ", i));
            for (boolean b : new boolean[]{Chars.isDigit(c), Chars.isLetter(c), Chars.isLetter(c) || Chars.isDigit(c), Chars.isWhiteSpace(c), Chars.isUpper(c), Chars.isLower(c)}) {
                sb.append(b ? '1' : '0');
            }
            sb.append(String.format(" %04X %04X", (int) Casing.upper(c), (int) Casing.lower(c)));
            if (!sb.toString().equals(expected[i])) wrong.add(expected[i] + " / Lunex " + sb.substring(5));
        }
        assertEquals("", String.join("\n", wrong), ".NET と違う文字（" + wrong.size() + "）");
    }
}
