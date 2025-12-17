package demo;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Recipe;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.tree.*;
import org.openrewrite.internal.lang.Nullable;

import java.util.*;

public class ExtractSqlRecipe extends Recipe {

    @Override
    public String getDisplayName() {
        return "Extract SQL (stable)";
    }

    @Override
    public String getDescription() {
        return "Extract SQL from constants, variables, string concat and StringBuilder without losing entries.";
    }

    @Override
    public JavaIsoVisitor<ExecutionContext> getVisitor() {
        return new Visitor();
    }

    // ================= SQL INFO =================

    static class SqlInfo {
        String sql;
        String source;     // CONST / LOCAL / BUILDER
        boolean executed;

        SqlInfo(String sql, String source) {
            this.sql = sql;
            this.source = source;
        }
    }

    // ================= VISITOR =================

    static class Visitor extends JavaIsoVisitor<ExecutionContext> {

        // class level
        private final Map<String, SqlInfo> classConsts = new HashMap<>();

        // method level
        private final Map<String, SqlInfo> localVars = new HashMap<>();
        private final Map<String, StringBuilder> builders = new HashMap<>();

        private final List<SqlInfo> allSqls = new ArrayList<>();

        // -------- class enter --------
        @Override
        public J.ClassDeclaration visitClassDeclaration(
                J.ClassDeclaration cd, ExecutionContext ctx) {

            classConsts.clear();
            return super.visitClassDeclaration(cd, ctx);
        }

        // -------- method enter --------
        @Override
        public J.MethodDeclaration visitMethodDeclaration(
                J.MethodDeclaration md, ExecutionContext ctx) {

            localVars.clear();
            builders.clear();
            return super.visitMethodDeclaration(md, ctx);
        }

        // -------- variable declarations --------
        @Override
        public J.VariableDeclarations visitVariableDeclarations(
                J.VariableDeclarations vd, ExecutionContext ctx) {

            // ===== static final String (class constants) =====
            if (vd.hasModifier(J.Modifier.Type.Static)
                    && vd.hasModifier(J.Modifier.Type.Final)
                    && isStringType(vd)) {

                vd.getVariables().forEach(v -> {
                    String sql = extractString(v.getInitializer());
                    if (sql != null && looksLikeSql(sql)) {
                        SqlInfo info = new SqlInfo(sql, "CONST");
                        classConsts.put(v.getSimpleName(), info);
                        allSqls.add(info);
                    }
                });
            }

            // ===== method local variables =====
            if (getCursor().firstEnclosing(J.MethodDeclaration.class) != null) {
                vd.getVariables().forEach(v -> {
                    String sql = extractString(v.getInitializer());
                    if (sql != null && looksLikeSql(sql)) {
                        SqlInfo info = new SqlInfo(sql, "LOCAL");
                        localVars.put(v.getSimpleName(), info);
                        allSqls.add(info);
                    }

                    // StringBuilder / StringBuffer
                    if (isBuilderType(vd)) {
                        builders.put(v.getSimpleName(), new StringBuilder());
                    }
                });
            }

            return super.visitVariableDeclarations(vd, ctx);
        }

        // -------- StringBuilder append --------
        @Override
        public J.MethodInvocation visitMethodInvocation(
                J.MethodInvocation mi, ExecutionContext ctx) {

            // sb.append("...")
            if ("append".equals(mi.getSimpleName())
                    && mi.getSelect() instanceof J.Identifier id
                    && builders.containsKey(id.getSimpleName())) {

                if (!mi.getArguments().isEmpty()) {
                    String s = extractString(mi.getArguments().get(0));
                    if (s != null) {
                        builders.get(id.getSimpleName()).append(s);
                    }
                }
            }

            // stmt.execute(...)
            if (isExecute(mi)) {
                markExecuted(mi.getArguments().get(0));
            }

            return super.visitMethodInvocation(mi, ctx);
        }

        // -------- finalize --------
        @Override
        public J.CompilationUnit visitCompilationUnit(
                J.CompilationUnit cu, ExecutionContext ctx) {

            J.CompilationUnit u = super.visitCompilationUnit(cu, ctx);

            // flush StringBuilder SQL
            builders.forEach((k, sb) -> {
                String sql = sb.toString();
                if (looksLikeSql(sql)) {
                    SqlInfo info = new SqlInfo(sql, "BUILDER");
                    allSqls.add(info);
                }
            });

            // final output (唯一出口)
            allSqls.forEach(s -> {
                System.out.println(
                        "[SQL]"
                                + (s.executed ? "[EXEC]" : "")
                                + "[" + s.source + "] "
                                + s.sql
                );
            });

            System.out.println("====== SQL Extract Done ======");
            return u;
        }

        // ================= helpers =================

        private boolean isExecute(J.MethodInvocation mi) {
            String name = mi.getSimpleName();
            return name.equals("execute")
                    || name.equals("executeQuery")
                    || name.equals("prepareStatement");
        }

        private void markExecuted(Expression arg) {
            if (arg instanceof J.Identifier id) {
                SqlInfo info = localVars.get(id.getSimpleName());
                if (info == null) {
                    info = classConsts.get(id.getSimpleName());
                }
                if (info != null) {
                    info.executed = true;
                }
            }
        }

        private boolean isStringType(J.VariableDeclarations vd) {
            return vd.getTypeExpression() != null
                    && vd.getTypeExpression().getType() == JavaType.Primitive.String;
        }

        private boolean isBuilderType(J.VariableDeclarations vd) {
            if (vd.getTypeExpression() == null) return false;
            JavaType t = vd.getTypeExpression().getType();
            return t != null && t.toString().contains("StringBuilder")
                    || t.toString().contains("StringBuffer");
        }

        @Nullable
        private String extractString(@Nullable Expression e) {
            if (e == null) return null;

            if (e instanceof J.Literal lit && lit.getValue() instanceof String) {
                return lit.getValue().toString();
            }

            if (e instanceof J.Binary bin && bin.getOperator() == J.Binary.Type.Addition) {
                String l = extractString(bin.getLeft());
                String r = extractString(bin.getRight());
                if (l != null && r != null) {
                    return l + r;
                }
            }

            if (e instanceof J.Identifier id) {
                SqlInfo info = localVars.get(id.getSimpleName());
                if (info == null) info = classConsts.get(id.getSimpleName());
                return info != null ? info.sql : null;
            }

            return null;
        }

        private boolean looksLikeSql(String s) {
            String t = s.toLowerCase(Locale.ROOT);
            return t.contains("select")
                    || t.contains("insert")
                    || t.contains("update")
                    || t.contains("delete");
        }
    }
}

