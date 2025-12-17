package demo;

import demo.ExtractSqlRecipe;
import org.openrewrite.*;
import org.openrewrite.internal.InMemoryLargeSourceSet;
import org.openrewrite.java.JavaParser;

import java.io.IOException;
import java.nio.file.*;
import java.util.List;
import java.util.stream.Collectors;

public class SqlExtractMain {

    public static void main(String[] args) throws Exception {

        Path sourceDir = Paths.get("src/test/java");

        // 1️⃣ 收集 Java 文件
        List<Path> javaFiles = Files.walk(sourceDir).filter(p -> p.toString().endsWith(".java")).toList();

        // 2️⃣ JavaParser（8.x）
        JavaParser parser = JavaParser.fromJavaVersion().build();

        InMemoryExecutionContext ctx = new InMemoryExecutionContext(Throwable::printStackTrace);

        List<SourceFile> sourceFiles = parser.parseInputs(javaFiles.stream().map(p -> new Parser.Input(p, () -> {
            try {
                return Files.newInputStream(p);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        })).collect(Collectors.toList()), sourceDir, ctx).toList();

        // 3️⃣ 关键：List → LargeSourceSet
        LargeSourceSet lss = new InMemoryLargeSourceSet(sourceFiles);

        // 4️⃣ 运行 Recipe（8.x 唯一正确方式）
        Recipe recipe = new ExtractSqlRecipe();
        recipe.run(lss, ctx);

        System.out.println("====== SQL Extract Done ======");
    }

//    public static void main(String[] args) throws IOException {
//
//        Path projectDir = Paths.get("src/main/java"); // ⚠️ 确认这里
//
//        JavaParser parser = JavaParser.fromJavaVersion()
//                .build();
//
//        List<SourceFile> sourceFiles = parser.parse(Files.readString(projectDir)).toList();
//
//        System.out.println("Parsed files count = " + sourceFiles.size());
//
//        ExecutionContext ctx = new InMemoryExecutionContext(Throwable::printStackTrace);
//
//        LargeSourceSet lss = new InMemoryLargeSourceSet(sourceFiles);
//
//        ExtractSqlRecipe recipe = new ExtractSqlRecipe();
//
//        recipe.run(lss, ctx);
//    }
}
