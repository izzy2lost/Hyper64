// SPDX-License-Identifier: GPL-2.0-only
package com.izzy2lost.hyper64;

import java.io.*;
import java.util.*;
import java.util.zip.*;
import java.nio.file.*;

final class Sets {
    static final String[] ids={"hng64","roadedge","sams64","xrally","bbust2","sams64_2","fatfurwa","buriki"};
    static final String[] titles={"System BIOS","Road’s Edge","Samurai Shodown 64","Xtreme Rally",
        "Beast Busters: Second Nightmare","Samurai Shodown 64: Warriors Rage","Fatal Fury: Wild Ambition","Buriki One"};
    static int index(String name) {
        for(int i=0;i<ids.length;i++) if((ids[i]+".zip").equalsIgnoreCase(name)) return i;
        return -1;
    }
    static String install(File folder,String name,InputStream src,InputStream manifest) throws IOException {
        int i=index(name);
        if(i<0) throw new IOException("Unknown filename. Use the ZIP names in the library.");
        String id=ids[i];
        File temp=File.createTempFile("import",".part",folder);
        try {
            try(OutputStream out=new FileOutputStream(temp)) {
                byte[] buffer=new byte[65536];
                long total=0;
                for(int n;(n=src.read(buffer))!=-1;) {
                    if((total+=n)>536870912L) throw new IOException("Archive exceeds 512 MiB");
                    out.write(buffer,0,n);
                }
            }
            HashSet<Long> found=new HashSet<>();
            try(ZipFile zip=new ZipFile(temp)) {
                Enumeration<? extends ZipEntry> entries=zip.entries();
                while(entries.hasMoreElements()) found.add(entries.nextElement().getCrc());
            }
            int expected=0,missing=0;
            String first="";
            BufferedReader reader=new BufferedReader(new InputStreamReader(manifest,"UTF-8"));
            for(String line;(line=reader.readLine())!=null;) {
                String[] fields=line.split(" ");
                if(!id.equals(fields[0])) continue;
                expected++;
                if(!found.contains(Long.parseLong(fields[2],16))) {
                    if(missing++==0) first=fields[1];
                }
            }
            if(missing==expected) throw new IOException("No matching ROMs for "+id);
            Files.move(temp.toPath(),new File(folder,id+".zip").toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            return missing==0 ? "Imported" : "Imported with "+missing+" unmatched CRCs including "+first;
        } finally { temp.delete(); }
    }
}
