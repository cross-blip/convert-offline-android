package org.offlineconvert.android;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Use the deployed SDKs and the native clang driver and LLD in the app's private directory. */
final class SiteCompiler {
    private SiteCompiler() {}
    private static String triple(String key) throws IOException {
        switch(key) {
            case "wasm": return "wasm32-unknown-wasip1";
            case "x86-64-linux": return "x86_64-unknown-linux-musl";
            case "x86-linux": return "i686-unknown-linux-musl";
            case "arm64-linux": return "aarch64-unknown-linux-musl";
            case "arm-linux": return "armv7-unknown-linux-musleabihf";
            case "riscv64-linux": return "riscv64-unknown-linux-musl";
            case "x86-64-windows": return "x86_64-w64-windows-gnu";
            case "x86-windows": return "i686-w64-windows-gnu";
            case "arm64-windows": return "aarch64-w64-windows-gnu";
            case "arm-windows": return "armv7-w64-windows-gnu";
            default: throw new IOException("Unknown compiler target");
        }
    }
    private static List<String> linkArgs(String output) throws IOException {
        Pattern quoted=Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"");
        List<String> cmd=new ArrayList<>();
        for (String line:output.split("\n")) {
            if (!line.startsWith(" \"")) continue;
            if (!cmd.isEmpty()) throw new IOException("Unexpected extra linker job");
            Matcher m=quoted.matcher(line);
            while(m.find())cmd.add(m.group(1).replaceAll("\\\\(.)","$1"));
        }
        if(cmd.size()<2)throw new IOException("Clang did not produce a linker command");
        return cmd.subList(1,cmd.size());
    }
    static void compile(Context c,NativeConverter cv,File dir,File input,File out,String from,String to)
            throws IOException,InterruptedException {
        String[] output=to.split(":");
        String target=triple(output[0]);
        boolean asm=from.endsWith(":asm"),cpp=from.equals("cpp"),wasm=target.startsWith("wasm");
        if(asm&&!from.equals(output[0]+":asm"))throw new IOException("Assembly and output architectures differ");
        File sdk=SiteTools.data(c,cv,"sdk-"+target);
        File common=SiteTools.data(c,cv,"sdk-resources");
        File resource=new File(sdk,"resource"),sysroot=new File(sdk,"sysroot");
        File bin=new File(c.getApplicationInfo().nativeLibraryDir);
        File clang=new File(bin,"libconvert_clang.so"),lld=new File(bin,"libconvert_link.so");
        List<String> flags=new ArrayList<>(Arrays.asList(clang.getPath(),"--driver-mode="+(cpp?"g++":"gcc"),
            "--target="+target,"--sysroot="+sysroot,"-resource-dir="+resource,"-isystem",new File(common,"resource/include").getPath(),"-O2"));
        if(wasm&&cpp)flags.add("-fwasm-exceptions");
        if(!wasm){
            flags.addAll(Arrays.asList("-rtlib=compiler-rt","-unwindlib=libunwind"));
            if(cpp)flags.add("-stdlib=libc++");
        }
        boolean assembly=output[1].equals("asm");
        File object=assembly?out:new File(dir,"out.o");
        List<String> compile=new ArrayList<>(flags);
        compile.addAll(Arrays.asList("-x",asm?"assembler":cpp?"c++":"c",input.getPath(),
                assembly?"-S":"-c","-o",object.getPath()));
        cv.execute(compile,input,object);
        if(assembly)return;
        List<String> plan=new ArrayList<>(flags);
        plan.addAll(Arrays.asList("-static","--ld-path="+lld.getPath(),"-###",object.getPath(),"-o",out.getPath()));
        String log=cv.execute(plan,input,out,false);
        List<String> link=new ArrayList<>(Arrays.asList(lld.getPath(),"-flavor",wasm?"wasm":"gnu"));
        for(String arg:linkArgs(log)){
            if(arg.equals("-lc++_shared") && target.contains("linux-musl")){
                link.add("-lc++");link.add("-lc++abi");
            }else link.add(arg);
        }
        cv.execute(link,input,out);
    }
}
