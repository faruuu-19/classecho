package org.classecho.app;
import java.io.*;
import java.nio.file.*;

public final class ModelFilesTest {
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    public static void main(String[] args)throws Exception {
        Path folder=Files.createTempDirectory("classecho-model-test");File source=folder.resolve("download.partial").toFile(),installed=folder.resolve("model.gguf").toFile();
        byte[] original={9,8,7,6},download={1,2,3,4,5,6};
        try {
            Files.write(installed.toPath(),original);Files.write(source.toPath(),download);
            String sha=ModelFiles.hash(source,()->false);
            try {ModelFiles.install(source,installed,7,sha);throw new AssertionError("Incomplete file installed");}catch(IOException expected){}
            check(java.util.Arrays.equals(original,Files.readAllBytes(installed.toPath())),"Incomplete download replaced existing model");
            try {ModelFiles.install(source,installed,6,"0".repeat(64));throw new AssertionError("Corrupt file installed");}catch(IOException expected){}
            check(source.exists(),"Failed validation must preserve download for explicit retry");
            check(java.util.Arrays.equals(original,Files.readAllBytes(installed.toPath())),"Corrupt download replaced existing model");
            try {ModelFiles.hash(source,()->true);throw new AssertionError("Hash cancellation ignored");}catch(InterruptedIOException expected){}
            ModelFiles.install(source,installed,6,sha);
            check(!source.exists(),"Verified file should be promoted without a second model copy");
            check(java.util.Arrays.equals(download,Files.readAllBytes(installed.toPath())),"Verified model content changed");
            check(ModelFiles.hash(installed,()->false).equals(sha),"Installed model checksum differs");
            System.out.println("Model download verification checks passed");
        }finally{Files.deleteIfExists(source.toPath());Files.deleteIfExists(installed.toPath());Files.deleteIfExists(folder);}
    }
}
