package com.devmind.ai.repository;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.Problem;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.AnnotationDeclaration;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.ArrayInitializerExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MemberValuePair;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NormalAnnotationExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.expr.SingleMemberAnnotationExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import com.github.javaparser.ast.nodeTypes.NodeWithAnnotations;
import com.github.javaparser.ast.type.ArrayType;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.Type;
import com.github.javaparser.ast.type.WildcardType;
import com.github.javaparser.resolution.declarations.ResolvedMethodDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedMethodLikeDeclaration;
import com.github.javaparser.resolution.types.ResolvedType;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.CombinedTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.JavaParserTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Component
public class JavaGraphAnalyzer {
    public GraphAnalysis analyze(List<StoredRepositoryFile> files) {
        return new Analysis(files).run();
    }

    private static final class Analysis {
        private static final Set<String> TEST_ANNOTATIONS = Set.of(
                "Test", "ParameterizedTest", "RepeatedTest", "TestFactory", "TestTemplate"
        );
        private static final Set<String> CONTROLLER_ANNOTATIONS = Set.of("RestController", "Controller");
        private static final Set<String> REPOSITORY_BASE_TYPES = Set.of(
                "JpaRepository", "CrudRepository", "PagingAndSortingRepository", "ReactiveCrudRepository"
        );
        private static final Set<String> HTTP_METHODS = Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS");
        private static final Map<String, String> MAPPING_HTTP_METHODS = Map.of(
                "GetMapping", "GET",
                "PostMapping", "POST",
                "PutMapping", "PUT",
                "PatchMapping", "PATCH",
                "DeleteMapping", "DELETE"
        );

        private final List<StoredRepositoryFile> sourceFiles;
        private final Map<String, StoredRepositoryFile> filesByPath = new LinkedHashMap<>();
        private final Map<String, List<String>> linesByPath = new LinkedHashMap<>();
        private final Map<String, String> packageByPath = new LinkedHashMap<>();
        private final Map<String, UUID> fileNodeIds = new LinkedHashMap<>();
        private final List<GraphNodeDraft> nodes = new ArrayList<>();
        private final List<GraphEdgeDraft> edges = new ArrayList<>();
        private final Set<String> edgeKeys = new HashSet<>();
        private final Map<TypeDeclaration<?>, TypeInfo> types = new IdentityHashMap<>();
        private final List<TypeInfo> typeInfos = new ArrayList<>();
        private final Map<String, UUID> typeIdsByQualifiedName = new LinkedHashMap<>();
        private final Map<CallableDeclaration<?>, UUID> callableIds = new IdentityHashMap<>();
        private final Map<String, UUID> methodIdsByKey = new LinkedHashMap<>();
        private final Map<String, UUID> tableNodeIds = new LinkedHashMap<>();
        private final Set<UUID> entityNodeIds = new HashSet<>();

        private Analysis(List<StoredRepositoryFile> sourceFiles) {
            this.sourceFiles = List.copyOf(sourceFiles);
        }

        private GraphAnalysis run() {
            for (StoredRepositoryFile file : sourceFiles) {
                filesByPath.put(file.path(), file);
                linesByPath.put(file.path(), file.content().lines().toList());
            }
            createFileNodes();

            try (TempSourceWorkspace workspace = TempSourceWorkspace.create(sourceFiles)) {
                Map<StoredRepositoryFile, CompilationUnit> units = parseWithSymbols(workspace);
                collectTypes(units);
                createMethods();
                createCallEdges();
                createInheritanceEdges();
                createDependencyEdges();
                createApiEndpoints();
                createDatabaseNodes();
                createRepositoryEntityEdges();
            }
            return new GraphAnalysis(List.copyOf(nodes), List.copyOf(edges));
        }

        private void createFileNodes() {
            for (StoredRepositoryFile file : sourceFiles) {
                UUID id = UUID.randomUUID();
                fileNodeIds.put(file.path(), id);
                nodes.add(new GraphNodeDraft(
                        id,
                        "FILE",
                        clip(fileName(file.path()), 512),
                        clip(file.path(), 2000),
                        file.path(),
                        null,
                        1,
                        Math.max(1, file.lineCount()),
                        file.test(),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null
                ));
            }
        }

        private Map<StoredRepositoryFile, CompilationUnit> parseWithSymbols(TempSourceWorkspace workspace) {
            ParserConfiguration baseConfig = new ParserConfiguration()
                    .setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21)
                    .setCharacterEncoding(StandardCharsets.UTF_8);
            JavaParser baseParser = new JavaParser(baseConfig);
            Map<StoredRepositoryFile, CompilationUnit> firstPass = new LinkedHashMap<>();
            Set<Path> sourceRoots = new LinkedHashSet<>();
            for (StoredRepositoryFile file : sourceFiles) {
                if (!"java".equals(file.language())) {
                    continue;
                }
                Path path = workspace.resolve(file.path());
                CompilationUnit unit = parseOrThrow(baseParser, path, file);
                firstPass.put(file, unit);
                sourceRoots.add(sourceRoot(workspace, file, unit));
            }

            CombinedTypeSolver typeSolver = new CombinedTypeSolver();
            typeSolver.add(new ReflectionTypeSolver());
            ParserConfiguration resolvedConfig = new ParserConfiguration()
                    .setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21)
                    .setCharacterEncoding(StandardCharsets.UTF_8)
                    .setSymbolResolver(new JavaSymbolSolver(typeSolver));
            for (Path sourceRoot : sourceRoots) {
                if (Files.isDirectory(sourceRoot)) {
                    typeSolver.add(new JavaParserTypeSolver(sourceRoot, resolvedConfig));
                }
            }
            JavaParser resolvedParser = new JavaParser(resolvedConfig);

            Map<StoredRepositoryFile, CompilationUnit> units = new LinkedHashMap<>();
            for (StoredRepositoryFile file : firstPass.keySet()) {
                units.put(file, parseOrThrow(resolvedParser, workspace.resolve(file.path()), file));
            }
            return units;
        }

        private CompilationUnit parseOrThrow(JavaParser parser, Path path, StoredRepositoryFile file) {
            try {
                ParseResult<CompilationUnit> result = parser.parse(path);
                if (!result.isSuccessful() || result.getResult().isEmpty()) {
                    String detail = result.getProblems().stream()
                            .findFirst()
                            .map(Problem::getMessage)
                            .orElse("unknown parser error");
                    throw new RepositoryAnalysisException("JAVA_PARSE_ERROR",
                            "Could not parse " + file.path() + ": " + detail);
                }
                return result.getResult().orElseThrow();
            } catch (IOException ex) {
                throw new RepositoryAnalysisException("JAVA_PARSE_ERROR",
                        "Could not read " + file.path(), ex);
            }
        }

        private Path sourceRoot(TempSourceWorkspace workspace, StoredRepositoryFile file, CompilationUnit unit) {
            String packageName = unit.getPackageDeclaration()
                    .map(declaration -> declaration.getNameAsString())
                    .orElse("");
            String fileName = fileName(file.path());
            String packagePath = packageName.replace('.', '/');
            String suffix = packagePath.isEmpty() ? fileName : packagePath + "/" + fileName;
            String relativeRoot = "";
            if (file.path().length() > suffix.length() && file.path().endsWith("/" + suffix)) {
                relativeRoot = file.path().substring(0, file.path().length() - suffix.length() - 1);
            } else if (!file.path().equals(suffix)) {
                int slash = file.path().lastIndexOf('/');
                relativeRoot = slash < 0 ? "" : file.path().substring(0, slash);
            }
            return relativeRoot.isEmpty() ? workspace.root() : workspace.resolve(relativeRoot);
        }

        private void collectTypes(Map<StoredRepositoryFile, CompilationUnit> units) {
            for (Map.Entry<StoredRepositoryFile, CompilationUnit> entry : units.entrySet()) {
                StoredRepositoryFile file = entry.getKey();
                String packageName = entry.getValue().getPackageDeclaration()
                        .map(declaration -> declaration.getNameAsString())
                        .orElse(null);
                packageByPath.put(file.path(), packageName);
                for (TypeDeclaration<?> type : entry.getValue().getTypes()) {
                    collectType(type, file, null);
                }
            }
        }

        private void collectType(TypeDeclaration<?> declaration, StoredRepositoryFile file, TypeInfo parent) {
            String qualifiedName = declaration.getFullyQualifiedName()
                    .orElseGet(() -> parent == null
                            ? packageName(declaration) + declaration.getNameAsString()
                            : parent.qualifiedName + "." + declaration.getNameAsString());
            UUID nodeId = UUID.randomUUID();
            int start = startLine(declaration);
            int end = endLine(declaration);
            UUID nodeParentId = parent == null ? fileNodeIds.get(file.path()) : parent.nodeId;
            TypeInfo info = new TypeInfo(declaration, file, nodeId, qualifiedName, file.test());
            types.put(declaration, info);
            typeInfos.add(info);
            typeIdsByQualifiedName.putIfAbsent(qualifiedName, nodeId);
            nodes.add(new GraphNodeDraft(
                    nodeId,
                    typeKind(declaration),
                    clip(declaration.getNameAsString(), 512),
                    clip(qualifiedName, 2000),
                    file.path(),
                    nodeParentId,
                    start,
                    end,
                    file.test(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    packageByPath.get(file.path()),
                    annotationText(declaration)
            ));
            addEdge("CONTAINS", nodeParentId, nodeId, qualifiedName, "DECLARED",
                    file.path(), start);
            for (BodyDeclaration<?> member : declaration.getMembers()) {
                if (member instanceof TypeDeclaration<?> nested) {
                    collectType(nested, file, info);
                }
            }
        }

        private void createMethods() {
            for (TypeInfo type : typeInfos) {
                for (BodyDeclaration<?> member : type.declaration.getMembers()) {
                    if (member instanceof CallableDeclaration<?> callable) {
                        createCallable(type, callable);
                    }
                }
            }
        }

        private void createCallable(TypeInfo type, CallableDeclaration<?> callable) {
            int start = startLine(callable);
            int end = endLine(callable);
            String signature = callableSignature(callable);
            String qualifiedName = type.qualifiedName + "#" + signature;
            boolean constructor = callable instanceof ConstructorDeclaration;
            boolean test = callable instanceof MethodDeclaration method
                    && hasAnyAnnotation(method, TEST_ANNOTATIONS);
            UUID nodeId = UUID.randomUUID();
            nodes.add(new GraphNodeDraft(
                    nodeId,
                    constructor ? "CONSTRUCTOR" : "METHOD",
                    clip(callable.getNameAsString(), 512),
                    clip(qualifiedName, 2000),
                    type.file.path(),
                    type.nodeId,
                    start,
                    end,
                    test,
                    clip(signature, 2000),
                    callable instanceof MethodDeclaration method ? clip(method.getType().asString(), 512) : null,
                    null,
                    null,
                    null,
                    packageByPath.get(type.file.path()),
                    annotationText(callable)
            ));
            callableIds.put(callable, nodeId);
            addEdge("CONTAINS", type.nodeId, nodeId, qualifiedName, "DECLARED",
                    type.file.path(), start);
            registerMethodKey(type, callable, signature, nodeId);
        }

        private void registerMethodKey(TypeInfo type, CallableDeclaration<?> callable,
                                       String fallbackSignature, UUID nodeId) {
            try {
                ResolvedMethodLikeDeclaration resolved = callable instanceof MethodDeclaration method
                        ? method.resolve()
                        : ((ConstructorDeclaration) callable).resolve();
                methodIdsByKey.putIfAbsent(resolved.getQualifiedSignature(), nodeId);
            } catch (RuntimeException ignored) {
                // The AST fallback below still lets declaration and call sites meet when resolution is unavailable.
            }
            methodIdsByKey.putIfAbsent(type.qualifiedName + "#" + fallbackSignature, nodeId);
        }

        private void createCallEdges() {
            for (TypeInfo type : typeInfos) {
                for (BodyDeclaration<?> member : type.declaration.getMembers()) {
                    if (!(member instanceof CallableDeclaration<?> callable)) {
                        continue;
                    }
                    UUID sourceId = callableIds.get(callable);
                    for (MethodCallExpr call : callable.findAll(MethodCallExpr.class)) {
                        if (!directlyOwnedBy(call, callable)) {
                            continue;
                        }
                        try {
                            ResolvedMethodDeclaration target = call.resolve();
                            UUID targetId = methodIdsByKey.get(target.getQualifiedSignature());
                            addEdge("CALLS", sourceId, targetId, target.getQualifiedSignature(), "RESOLVED",
                                    type.file.path(), line(call));
                        } catch (RuntimeException ignored) {
                            // External or unresolved calls are not guessed into the graph.
                        }
                    }
                    for (ObjectCreationExpr creation : callable.findAll(ObjectCreationExpr.class)) {
                        if (!directlyOwnedBy(creation, callable)) {
                            continue;
                        }
                        try {
                            UUID targetId = methodIdsByKey.get(creation.resolve().getQualifiedSignature());
                            addEdge("CALLS", sourceId, targetId,
                                    creation.getType().getNameWithScope(), "RESOLVED",
                                    type.file.path(), line(creation));
                        } catch (RuntimeException ignored) {
                            // External or unresolved constructors are omitted.
                        }
                    }
                }
            }
        }

        private void createInheritanceEdges() {
            for (TypeInfo type : typeInfos) {
                if (type.declaration instanceof ClassOrInterfaceDeclaration declaration) {
                    for (ClassOrInterfaceType extended : declaration.getExtendedTypes()) {
                        addInheritance(type, "EXTENDS", extended);
                    }
                    for (ClassOrInterfaceType implemented : declaration.getImplementedTypes()) {
                        addInheritance(type, "IMPLEMENTS", implemented);
                    }
                } else if (type.declaration instanceof EnumDeclaration declaration) {
                    for (ClassOrInterfaceType implemented : declaration.getImplementedTypes()) {
                        addInheritance(type, "IMPLEMENTS", implemented);
                    }
                } else if (type.declaration instanceof RecordDeclaration declaration) {
                    for (ClassOrInterfaceType implemented : declaration.getImplementedTypes()) {
                        addInheritance(type, "IMPLEMENTS", implemented);
                    }
                }
            }
        }

        private void addInheritance(TypeInfo source, String kind, ClassOrInterfaceType type) {
            UUID targetId = resolveTypeId(type);
            addEdge(kind, source.nodeId, targetId, type.getNameWithScope(), "RESOLVED",
                    source.file.path(), line(type));
        }

        private void createDependencyEdges() {
            for (TypeInfo type : typeInfos) {
                for (BodyDeclaration<?> member : type.declaration.getMembers()) {
                    if (member instanceof FieldDeclaration field) {
                        field.getVariables().forEach(variable -> addTypeDependencies(
                                variable.getType(), type, type.file.path(), startLine(field)));
                    } else if (member instanceof MethodDeclaration method) {
                        addTypeDependencies(method.getType(), type, type.file.path(), startLine(method));
                        method.getParameters().forEach(parameter -> addTypeDependencies(
                                parameter.getType(), type, type.file.path(), startLine(method)));
                    } else if (member instanceof ConstructorDeclaration constructor) {
                        constructor.getParameters().forEach(parameter -> addTypeDependencies(
                                parameter.getType(), type, type.file.path(), startLine(constructor)));
                    }
                }
            }
        }

        private void addTypeDependencies(Type type, TypeInfo source, String filePath, int lineNumber) {
            if (type instanceof ClassOrInterfaceType classType) {
                UUID targetId = resolveTypeId(classType);
                if (targetId != null && !targetId.equals(source.nodeId)) {
                    addEdge("DEPENDS_ON", source.nodeId, targetId, classType.getNameWithScope(), "RESOLVED",
                            filePath, lineNumber);
                }
                classType.getTypeArguments().ifPresent(arguments ->
                        arguments.forEach(argument -> addTypeDependencies(argument, source, filePath, lineNumber)));
            } else if (type instanceof ArrayType arrayType) {
                addTypeDependencies(arrayType.getComponentType(), source, filePath, lineNumber);
            } else if (type instanceof WildcardType wildcardType) {
                wildcardType.getExtendedType().ifPresent(bound ->
                        addTypeDependencies(bound, source, filePath, lineNumber));
                wildcardType.getSuperType().ifPresent(bound ->
                        addTypeDependencies(bound, source, filePath, lineNumber));
            }
        }

        private void createApiEndpoints() {
            for (TypeInfo type : typeInfos) {
                if (!isController(type.declaration)) {
                    continue;
                }
                AnnotationExpr classMapping = findAnnotation(type.declaration, "RequestMapping");
                List<String> basePaths = classMapping == null ? List.of("") : annotationPaths(classMapping);
                for (BodyDeclaration<?> member : type.declaration.getMembers()) {
                    if (!(member instanceof MethodDeclaration method)) {
                        continue;
                    }
                    AnnotationExpr mapping = findMappingAnnotation(method);
                    if (mapping == null) {
                        continue;
                    }
                    UUID handlerId = callableIds.get(method);
                    if (handlerId == null) {
                        continue;
                    }
                    List<String> methodPaths = annotationPaths(mapping);
                    Set<String> httpMethods = methodHttpMethods(mapping);
                    for (String basePath : basePaths) {
                        for (String methodPath : methodPaths) {
                            String route = combineRoute(basePath, methodPath);
                            for (String httpMethod : httpMethods) {
                                createApiNode(type, handlerId, httpMethod, route, mapping);
                            }
                        }
                    }
                }
            }
        }

        private void createApiNode(TypeInfo type, UUID handlerId, String httpMethod,
                                   String route, AnnotationExpr annotation) {
            UUID nodeId = UUID.randomUUID();
            String displayName = httpMethod + " " + route;
            int annotationLine = line(annotation);
            nodes.add(new GraphNodeDraft(
                    nodeId,
                    "API_ENDPOINT",
                    clip(displayName, 512),
                    clip(displayName, 2000),
                    type.file.path(),
                    type.nodeId,
                    annotationLine,
                    annotationLine,
                    false,
                    null,
                    null,
                    clip(httpMethod, 16),
                    clip(route, 512),
                    null,
                    packageByPath.get(type.file.path()),
                    annotation.getName().getIdentifier()
            ));
            addEdge("CONTAINS", type.nodeId, nodeId, displayName, "ANNOTATION",
                    type.file.path(), annotationLine);
            addEdge("HANDLED_BY", nodeId, handlerId, displayName, "ANNOTATION",
                    type.file.path(), annotationLine);
        }

        private void createDatabaseNodes() {
            for (TypeInfo type : typeInfos) {
                AnnotationExpr entity = findAnnotation(type.declaration, "Entity");
                if (entity == null) {
                    continue;
                }
                AnnotationExpr table = findAnnotation(type.declaration, "Table");
                String tableName = table == null ? null : annotationNamedString(table, "name");
                if (tableName == null || tableName.isBlank()) {
                    tableName = snakeCase(type.declaration.getNameAsString());
                }
                tableName = clip(tableName, 255);
                UUID tableId = tableNodeIds.get(tableName);
                int evidenceLine = table == null ? startLine(type.declaration) : line(table);
                String resolution = table == null ? "CONVENTION" : "ANNOTATION";
                if (tableId == null) {
                    tableId = UUID.randomUUID();
                    tableNodeIds.put(tableName, tableId);
                    nodes.add(new GraphNodeDraft(
                            tableId,
                            "DATABASE_TABLE",
                            tableName,
                            tableName,
                            type.file.path(),
                            type.nodeId,
                            evidenceLine,
                            evidenceLine,
                            false,
                            null,
                            null,
                            null,
                            null,
                            tableName,
                            packageByPath.get(type.file.path()),
                            table == null ? "Entity" : "Entity, Table"
                    ));
                    addEdge("CONTAINS", type.nodeId, tableId, tableName, resolution,
                            type.file.path(), evidenceLine);
                }
                addEdge("MAPS_TO_TABLE", type.nodeId, tableId, tableName, resolution,
                        type.file.path(), evidenceLine);
                entityNodeIds.add(type.nodeId);
            }
        }

        private void createRepositoryEntityEdges() {
            for (TypeInfo type : typeInfos) {
                if (!(type.declaration instanceof ClassOrInterfaceDeclaration declaration)
                        || !declaration.isInterface()) {
                    continue;
                }
                for (ClassOrInterfaceType extended : declaration.getExtendedTypes()) {
                    String baseName = extended.getName().getIdentifier();
                    if (!REPOSITORY_BASE_TYPES.contains(baseName)) {
                        continue;
                    }
                    Optional<com.github.javaparser.ast.NodeList<Type>> arguments = extended.getTypeArguments();
                    if (arguments.isEmpty() || arguments.get().isEmpty()) {
                        continue;
                    }
                    UUID entityId = resolveTypeId(arguments.get().get(0));
                    if (entityId == null || !entityNodeIds.contains(entityId)) {
                        continue;
                    }
                    addEdge("USES_ENTITY", type.nodeId, entityId, baseName + " entity", "RESOLVED",
                            type.file.path(), line(extended));
                    for (BodyDeclaration<?> member : type.declaration.getMembers()) {
                        if (member instanceof MethodDeclaration method) {
                            UUID methodId = callableIds.get(method);
                            addEdge("ACCESSES_ENTITY", methodId, entityId, baseName + " entity", "INFERRED",
                                    type.file.path(), startLine(method));
                        }
                    }
                }
            }
        }

        private UUID resolveTypeId(Type type) {
            if (!(type instanceof ClassOrInterfaceType classType)) {
                return null;
            }
            try {
                ResolvedType resolved = classType.resolve();
                if (resolved.isReferenceType()) {
                    String qualifiedName = resolved.asReferenceType().getQualifiedName();
                    return typeIdsByQualifiedName.get(qualifiedName);
                }
            } catch (RuntimeException ignored) {
                // Unresolved external types never become guessed edges.
            }
            return null;
        }

        private void addEdge(String kind, UUID sourceId, UUID targetId, String targetLabel,
                             String resolution, String filePath, int lineNumber) {
            if (sourceId == null || targetId == null) {
                return;
            }
            String key = kind + "|" + sourceId + "|" + targetId + "|" + filePath + "|" + lineNumber;
            if (!edgeKeys.add(key)) {
                return;
            }
            edges.add(new GraphEdgeDraft(
                    kind,
                    sourceId,
                    targetId,
                    clip(targetLabel, 2000),
                    resolution,
                    filePath,
                    lineNumber,
                    clip(evidence(filePath, lineNumber), 1000)
            ));
        }

        private String evidence(String filePath, int lineNumber) {
            List<String> lines = linesByPath.getOrDefault(filePath, List.of());
            if (lineNumber <= 0 || lineNumber > lines.size()) {
                return "line " + lineNumber;
            }
            String text = lines.get(lineNumber - 1).trim();
            return text.isEmpty() ? "blank line" : text;
        }

        private boolean directlyOwnedBy(Node node, CallableDeclaration<?> owner) {
            Node current = node.getParentNode().orElse(null);
            while (current != null) {
                if (current instanceof CallableDeclaration<?> callable) {
                    return callable == owner;
                }
                current = current.getParentNode().orElse(null);
            }
            return false;
        }

        private boolean isController(TypeDeclaration<?> declaration) {
            for (AnnotationExpr annotation : declaration.getAnnotations()) {
                if (CONTROLLER_ANNOTATIONS.contains(annotation.getName().getIdentifier())) {
                    return true;
                }
            }
            return false;
        }

        private AnnotationExpr findMappingAnnotation(MethodDeclaration method) {
            for (AnnotationExpr annotation : method.getAnnotations()) {
                String name = annotation.getName().getIdentifier();
                if ("RequestMapping".equals(name) || MAPPING_HTTP_METHODS.containsKey(name)) {
                    return annotation;
                }
            }
            return null;
        }

        private Set<String> methodHttpMethods(AnnotationExpr annotation) {
            String mapping = MAPPING_HTTP_METHODS.get(annotation.getName().getIdentifier());
            if (mapping != null) {
                return Set.of(mapping);
            }
            Set<String> methods = new LinkedHashSet<>();
            for (MemberValuePair pair : pairs(annotation)) {
                if (!"method".equals(pair.getNameAsString())) {
                    continue;
                }
                for (String method : expressionNames(pair.getValue())) {
                    if (HTTP_METHODS.contains(method)) {
                        methods.add(method);
                    }
                }
            }
            return methods.isEmpty() ? Set.of("ANY") : methods;
        }

        private List<String> annotationPaths(AnnotationExpr annotation) {
            List<String> paths = new ArrayList<>();
            if (annotation instanceof SingleMemberAnnotationExpr single) {
                paths.addAll(stringValues(single.getMemberValue()));
            } else {
                for (MemberValuePair pair : pairs(annotation)) {
                    if ("value".equals(pair.getNameAsString()) || "path".equals(pair.getNameAsString())) {
                        paths.addAll(stringValues(pair.getValue()));
                    }
                }
            }
            if (paths.isEmpty()) {
                paths.add("");
            }
            return paths;
        }

        private String annotationNamedString(AnnotationExpr annotation, String name) {
            for (MemberValuePair pair : pairs(annotation)) {
                if (name.equals(pair.getNameAsString())) {
                    List<String> values = stringValues(pair.getValue());
                    if (!values.isEmpty()) {
                        return values.get(0);
                    }
                }
            }
            return null;
        }

        private List<MemberValuePair> pairs(AnnotationExpr annotation) {
            if (annotation instanceof NormalAnnotationExpr normal) {
                return normal.getPairs();
            }
            return List.of();
        }

        private List<String> stringValues(Expression expression) {
            if (expression instanceof StringLiteralExpr literal) {
                return List.of(literal.asString());
            }
            if (expression instanceof ArrayInitializerExpr array) {
                List<String> values = new ArrayList<>();
                for (Expression value : array.getValues()) {
                    values.addAll(stringValues(value));
                }
                return values;
            }
            return List.of();
        }

        private List<String> expressionNames(Expression expression) {
            List<String> names = new ArrayList<>();
            if (expression instanceof ArrayInitializerExpr array) {
                for (Expression value : array.getValues()) {
                    names.addAll(expressionNames(value));
                }
            } else {
                String text = expression.toString();
                int dot = text.lastIndexOf('.');
                names.add(dot >= 0 ? text.substring(dot + 1) : text);
            }
            return names;
        }

        private AnnotationExpr findAnnotation(NodeWithAnnotations<?> node, String simpleName) {
            for (AnnotationExpr annotation : node.getAnnotations()) {
                if (simpleName.equals(annotation.getName().getIdentifier())) {
                    return annotation;
                }
            }
            return null;
        }

        private boolean hasAnyAnnotation(CallableDeclaration<?> declaration, Set<String> names) {
            for (AnnotationExpr annotation : declaration.getAnnotations()) {
                if (names.contains(annotation.getName().getIdentifier())) {
                    return true;
                }
            }
            return false;
        }

        private String annotationText(NodeWithAnnotations<?> node) {
            String joined = node.getAnnotations().stream()
                    .map(annotation -> annotation.getName().getIdentifier())
                    .distinct()
                    .collect(Collectors.joining(", "));
            return clip(joined.isEmpty() ? null : joined, 2000);
        }

        private String combineRoute(String basePath, String methodPath) {
            String base = normalizePathPart(basePath);
            String method = normalizePathPart(methodPath);
            String route;
            if (base.isEmpty()) {
                route = method;
            } else if (method.isEmpty()) {
                route = base;
            } else {
                route = base + method;
            }
            if (route.isEmpty()) {
                return "/";
            }
            return route.startsWith("/") ? route : "/" + route;
        }

        private String normalizePathPart(String path) {
            if (path == null || path.isBlank()) {
                return "";
            }
            String normalized = path.trim();
            while (normalized.endsWith("/") && normalized.length() > 1) {
                normalized = normalized.substring(0, normalized.length() - 1);
            }
            return "/".equals(normalized) ? "" : normalized;
        }

        private String callableSignature(CallableDeclaration<?> callable) {
            String parameters = callable.getParameters().stream()
                    .map(parameter -> parameter.getType().asString())
                    .collect(Collectors.joining(", "));
            return callable.getNameAsString() + "(" + parameters + ")";
        }

        private String typeKind(TypeDeclaration<?> declaration) {
            if (declaration instanceof ClassOrInterfaceDeclaration classDeclaration) {
                return classDeclaration.isInterface() ? "INTERFACE" : "CLASS";
            }
            if (declaration instanceof EnumDeclaration) {
                return "ENUM";
            }
            if (declaration instanceof RecordDeclaration) {
                return "RECORD";
            }
            if (declaration instanceof AnnotationDeclaration) {
                return "ANNOTATION";
            }
            return "TYPE";
        }

        private String packageName(TypeDeclaration<?> declaration) {
            return declaration.findCompilationUnit()
                    .flatMap(CompilationUnit::getPackageDeclaration)
                    .map(packageDeclaration -> packageDeclaration.getNameAsString() + ".")
                    .orElse("");
        }

        private int startLine(Node node) {
            return node.getRange().map(range -> range.begin.line).orElse(1);
        }

        private int endLine(Node node) {
            return node.getRange().map(range -> range.end.line).orElse(startLine(node));
        }

        private int line(Node node) {
            return startLine(node);
        }

        private String snakeCase(String name) {
            return name.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
        }

        private String fileName(String path) {
            int slash = path.lastIndexOf('/');
            return slash < 0 ? path : path.substring(slash + 1);
        }

        private String clip(String value, int maxLength) {
            if (value == null || value.length() <= maxLength) {
                return value;
            }
            return value.substring(0, maxLength);
        }

        private record TypeInfo(TypeDeclaration<?> declaration, StoredRepositoryFile file,
                                UUID nodeId, String qualifiedName, boolean test) {
        }
    }
}
