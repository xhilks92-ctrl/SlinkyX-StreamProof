import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Stream;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

public final class PatchJar {
    private static final String STREAM = "dev/slinky/client/stream/StreamProof";
    private static final String PATCH_TARGET = "dev/slinky/client/hook/ForgeUiSurface";
    private static final String PATCH_HOOKS = "dev/slinky/client/hook/RenderHooks";

    public static void main(String[] args) throws Exception {
        File original = new File(args[0]);
        File classes = new File(args[1]);
        File output = new File(args[2]);
        File[] libraries = new File[args.length - 3];
        for (int i = 3; i < args.length; i++) {
            libraries[i - 3] = new File(args[i]);
        }

        Set<String> written = new HashSet<>();
        try (JarFile source = new JarFile(original); JarOutputStream target = new JarOutputStream(new FileOutputStream(output))) {
            byte[] manifest = readEntry(source, "META-INF/MANIFEST.MF");
            if (manifest != null) {
                writeEntry(target, written, "META-INF/MANIFEST.MF", manifest);
            }

            writeLibraries(target, written, libraries);
            writeClasses(target, written, classes);

            Enumeration<JarEntry> entries = source.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                String name = entry.getName();
                if (entry.isDirectory() || "META-INF/MANIFEST.MF".equals(name)) {
                    continue;
                }

                byte[] bytes;
                if ("dev/slinky/client/hook/ForgeUiSurface.class".equals(name)) {
                    bytes = patchSurface(readAll(source, entry));
                } else if ("dev/slinky/client/hook/RenderHooks.class".equals(name)) {
                    bytes = patchHooks(readAll(source, entry));
                } else {
                    bytes = readAll(source, entry);
                }

                writeEntry(target, written, name, bytes);
            }
        }

        System.out.println("wrote " + output + " (" + output.length() + " bytes)");
    }

    private static byte[] patchSurface(byte[] input) {
        ClassReader reader = new ClassReader(input);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);
        MethodNode present = null;
        for (MethodNode method : node.methods) {
            if ("present".equals(method.name) && "(D)V".equals(method.desc)) {
                present = method;
                break;
            }
        }

        if (present == null) {
            throw new IllegalStateException("ForgeUiSurface.present(D)V missing");
        }

        InsnList begin = new InsnList();
        begin.add(new VarInsnNode(Opcodes.ALOAD, 0));
        begin.add(new FieldInsnNode(Opcodes.GETFIELD, PATCH_TARGET, "width", "I"));
        begin.add(new VarInsnNode(Opcodes.ALOAD, 0));
        begin.add(new FieldInsnNode(Opcodes.GETFIELD, PATCH_TARGET, "height", "I"));
        begin.add(new MethodInsnNode(Opcodes.INVOKESTATIC, STREAM, "beginUi", "(II)V", false));
        present.instructions.insert(begin);

        AbstractInsnNode[] instructions = present.instructions.toArray();
        for (AbstractInsnNode instruction : instructions) {
            if (instruction.getOpcode() == Opcodes.RETURN) {
                InsnList end = new InsnList();
                end.add(new MethodInsnNode(Opcodes.INVOKESTATIC, STREAM, "endUi", "()V", false));
                present.instructions.insertBefore(instruction, end);
            }
        }

        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static byte[] patchHooks(byte[] input) {
        ClassReader reader = new ClassReader(input);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);
        MethodNode beforeDisplay = null;
        for (MethodNode method : node.methods) {
            if ("beforeDisplay".equals(method.name) && "()V".equals(method.desc)) {
                beforeDisplay = method;
                break;
            }
        }

        if (beforeDisplay == null) {
            throw new IllegalStateException("RenderHooks.beforeDisplay()V missing");
        }

        AbstractInsnNode[] instructions = beforeDisplay.instructions.toArray();
        for (AbstractInsnNode instruction : instructions) {
            if (instruction.getOpcode() == Opcodes.RETURN) {
                InsnList sync = new InsnList();
                sync.add(new MethodInsnNode(Opcodes.INVOKESTATIC, STREAM, "syncUiVisibility", "()V", false));
                beforeDisplay.instructions.insertBefore(instruction, sync);
            }
        }

        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static void writeLibraries(JarOutputStream target, Set<String> written, File[] libraries) throws IOException {
        for (File library : libraries) {
            try (JarFile jar = new JarFile(library)) {
                Enumeration<JarEntry> entries = jar.entries();
                while (entries.hasMoreElements()) {
                    JarEntry entry = entries.nextElement();
                    String name = entry.getName();
                    if (entry.isDirectory() || !name.startsWith("com/sun/jna/")) {
                        continue;
                    }

                    writeEntry(target, written, name, readAll(jar, entry));
                }
            }
        }
    }

    private static void writeClasses(JarOutputStream target, Set<String> written, File classes) throws IOException {
        Path root = classes.toPath();
        try (Stream<Path> stream = Files.walk(root)) {
            stream.filter(Files::isRegularFile).forEach(path -> {
                try {
                    String name = root.relativize(path).toString().replace(File.separatorChar, '/');
                    writeEntry(target, written, name, Files.readAllBytes(path));
                } catch (IOException exception) {
                    throw new RuntimeException(exception);
                }
            });
        }
    }

    private static void writeEntry(JarOutputStream target, Set<String> written, String name, byte[] data) throws IOException {
        if (!written.add(name)) {
            return;
        }

        JarEntry entry = new JarEntry(name);
        target.putNextEntry(entry);
        target.write(data);
        target.closeEntry();
    }

    private static byte[] readAll(JarFile jar, JarEntry entry) throws IOException {
        try (InputStream input = jar.getInputStream(entry)) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
            return output.toByteArray();
        }
    }

    private static byte[] readEntry(JarFile jar, String name) throws IOException {
        JarEntry entry = jar.getJarEntry(name);
        return entry == null ? null : readAll(jar, entry);
    }

    private static byte[] readFile(File file) throws IOException {
        try (FileInputStream input = new FileInputStream(file)) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
            return output.toByteArray();
        }
    }
}
