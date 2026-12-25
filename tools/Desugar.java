import org.objectweb.asm.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Turns Java 8 lambdas in a jar into plain classes, because dx can't. Gradle's D8 does this by itself. */
public class Desugar {
    static final Map<String, byte[]> extra = new LinkedHashMap<>();

    public static void main(String[] a) throws Exception {
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(Path.of(a[0]))); ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(Path.of(a[1])))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                if (!e.getName().endsWith(".class") || e.getName().startsWith("META-INF/")) continue;
                out.putNextEntry(new ZipEntry(e.getName()));
                out.write(change(in.readAllBytes()));
            }
            for (Map.Entry<String, byte[]> x : extra.entrySet()) { out.putNextEntry(new ZipEntry(x.getKey() + ".class")); out.write(x.getValue()); }
        }
        System.out.println(a[0] + ": " + extra.size() + " lambdas");
    }

    static byte[] change(byte[] b) {
        ClassReader r = new ClassReader(b);
        ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        r.accept(new ClassVisitor(Opcodes.ASM9, w) {
            String me; int n;
            @Override public void visit(int v, int acc, String name, String s, String sup, String[] i) { me = name; super.visit(v, acc, name, s, sup, i); }
            @Override public MethodVisitor visitMethod(int acc, String name, String d, String s, String[] ex) {
                if (name.contains("lambda$")) acc &= ~Opcodes.ACC_PRIVATE;
                return new MethodVisitor(Opcodes.ASM9, super.visitMethod(acc, name, d, s, ex)) {
                    @Override public void visitMethodInsn(int op, String o, String m, String md, boolean itf) {
                        super.visitMethodInsn(op == Opcodes.INVOKESPECIAL && m.contains("lambda$") ? Opcodes.INVOKEVIRTUAL : op, o, m, md, itf);
                    }
                    @Override public void visitInvokeDynamicInsn(String iname, String idesc, Handle bsm, Object... args) {
                        if (!bsm.getOwner().equals("java/lang/invoke/LambdaMetafactory")) throw new IllegalStateException(bsm.toString());
                        String cls = me + "$$Lambda" + n++;
                        make(cls, iname, idesc, (Type) args[0], (Handle) args[1], (Type) args[2]);
                        super.visitMethodInsn(Opcodes.INVOKESTATIC, cls, "of", idesc, false);
                    }
                };
            }
        }, 0);
        return w.toByteArray();
    }

    static final String[] BOX = {"java/lang/Void", "java/lang/Boolean", "java/lang/Character", "java/lang/Byte", "java/lang/Short", "java/lang/Integer", "java/lang/Float", "java/lang/Long", "java/lang/Double"};

    /** The lambda gets a boxed number, but its body may want the plain one. */
    static void unbox(MethodVisitor m, Type have, Handle impl, int at) {
        Type[] want = Type.getArgumentTypes(impl.getDesc());
        if (impl.getTag() != Opcodes.H_INVOKESTATIC && impl.getTag() != Opcodes.H_NEWINVOKESPECIAL) at--;
        if (at < 0 || at >= want.length || want[at].getSort() >= Type.ARRAY || have.getSort() != Type.OBJECT) return;
        m.visitMethodInsn(Opcodes.INVOKEVIRTUAL, have.getInternalName(), want[at].getClassName() + "Value", "()" + want[at].getDescriptor(), false);
    }

    static void make(String cls, String name, String fdesc, Type erased, Handle impl, Type inst) {
        ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        Type[] caps = Type.getArgumentTypes(fdesc);
        w.visit(Opcodes.V1_8, Opcodes.ACC_FINAL | Opcodes.ACC_SYNTHETIC, cls, null, "java/lang/Object", new String[]{Type.getReturnType(fdesc).getInternalName()});
        for (int i = 0; i < caps.length; i++) w.visitField(Opcodes.ACC_FINAL, "f" + i, caps[i].getDescriptor(), null, null);
        String ctor = Type.getMethodDescriptor(Type.VOID_TYPE, caps);
        MethodVisitor m = w.visitMethod(0, "<init>", ctor, null, null);
        m.visitCode(); m.visitVarInsn(Opcodes.ALOAD, 0); m.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        int s = 1;
        for (int i = 0; i < caps.length; i++) { m.visitVarInsn(Opcodes.ALOAD, 0); m.visitVarInsn(caps[i].getOpcode(Opcodes.ILOAD), s); m.visitFieldInsn(Opcodes.PUTFIELD, cls, "f" + i, caps[i].getDescriptor()); s += caps[i].getSize(); }
        m.visitInsn(Opcodes.RETURN); m.visitMaxs(0, 0); m.visitEnd();
        m = w.visitMethod(Opcodes.ACC_STATIC, "of", fdesc, null, null);
        m.visitCode(); m.visitTypeInsn(Opcodes.NEW, cls); m.visitInsn(Opcodes.DUP); s = 0;
        for (Type c : caps) { m.visitVarInsn(c.getOpcode(Opcodes.ILOAD), s); s += c.getSize(); }
        m.visitMethodInsn(Opcodes.INVOKESPECIAL, cls, "<init>", ctor, false); m.visitInsn(Opcodes.ARETURN); m.visitMaxs(0, 0); m.visitEnd();
        m = w.visitMethod(Opcodes.ACC_PUBLIC, name, erased.getDescriptor(), null, null);
        m.visitCode();
        if (impl.getTag() == Opcodes.H_NEWINVOKESPECIAL) { m.visitTypeInsn(Opcodes.NEW, impl.getOwner()); m.visitInsn(Opcodes.DUP); }
        for (int i = 0; i < caps.length; i++) { m.visitVarInsn(Opcodes.ALOAD, 0); m.visitFieldInsn(Opcodes.GETFIELD, cls, "f" + i, caps[i].getDescriptor()); }
        Type[] from = erased.getArgumentTypes(), to = inst.getArgumentTypes(); s = 1;
        for (int i = 0; i < from.length; i++) { m.visitVarInsn(from[i].getOpcode(Opcodes.ILOAD), s); s += from[i].getSize(); if (!from[i].equals(to[i])) m.visitTypeInsn(Opcodes.CHECKCAST, to[i].getInternalName()); unbox(m, to[i], impl, caps.length + i); }
        int op = switch (impl.getTag()) { case Opcodes.H_INVOKESTATIC -> Opcodes.INVOKESTATIC; case Opcodes.H_INVOKEINTERFACE -> Opcodes.INVOKEINTERFACE; case Opcodes.H_NEWINVOKESPECIAL -> Opcodes.INVOKESPECIAL; default -> Opcodes.INVOKEVIRTUAL; };
        m.visitMethodInsn(op, impl.getOwner(), impl.getName(), impl.getDesc(), impl.isInterface());
        Type ret = erased.getReturnType(), got = impl.getTag() == Opcodes.H_NEWINVOKESPECIAL ? ret : Type.getReturnType(impl.getDesc());
        if (ret.getSort() == Type.OBJECT && got.getSort() < Type.ARRAY) { String box = BOX[got.getSort()]; m.visitMethodInsn(Opcodes.INVOKESTATIC, box, "valueOf", "(" + got.getDescriptor() + ")L" + box + ";", false); got = ret; }
        if (ret.getSort() == Type.VOID) { if (got.getSize() == 1) m.visitInsn(Opcodes.POP); m.visitInsn(Opcodes.RETURN); } else m.visitInsn(ret.getOpcode(Opcodes.IRETURN));
        m.visitMaxs(0, 0); m.visitEnd(); w.visitEnd();
        extra.put(cls, w.toByteArray());
    }
}
