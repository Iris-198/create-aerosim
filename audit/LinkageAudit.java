// SPDX-License-Identifier: MPL-2.0

import java.util.*;import java.util.zip.*;import java.io.*;
import org.objectweb.asm.*;import org.objectweb.asm.tree.*;
/** Offline linkage audit: checks every aerocore->aerocore method/field reference in the built JAR
 *  against the JAR itself plus its compile-time dependency JARs. */
public class LinkageAudit {
  static Map<String,Set<String>> methods=new HashMap<>(),fields=new HashMap<>();
  static Map<String,byte[]> classes=new HashMap<>();
  static Map<String,String> supers=new HashMap<>();
  static Map<String,Integer> access=new HashMap<>();
  static int resolveMethod(String owner,String name,String desc){
    var seen=new HashSet<String>();
    while(owner!=null&&seen.add(owner)){
      if(methods.containsKey(owner)&&methods.get(owner).contains(name+desc))return 1;
      Integer acc=access.get(owner);
      boolean iface=acc!=null&&(acc&Opcodes.ACC_INTERFACE)!=0;
      if(iface&&(name.equals("equals")&&desc.equals("(Ljava/lang/Object;)Z")||name.equals("hashCode")&&desc.equals("()I")||name.equals("toString")&&desc.equals("()Ljava/lang/String;")))return 1;
      // JDK superclasses (java.lang.Enum, java.util collections) are supplied by the runtime.
      if(owner.startsWith("java/")||owner.startsWith("jdk/")||owner.startsWith("sun/"))return 1;
      if(!classes.containsKey(owner+".class"))return -1;
      var sup=supers.get(owner);
      if(sup==null||sup.equals("java/lang/Object"))return 0;
      owner=sup;
    }
    return -1;
  }
  static int resolveField(String owner,String name){
    var seen=new HashSet<String>();
    while(owner!=null&&seen.add(owner)){
      if(fields.containsKey(owner)&&fields.get(owner).contains(name))return 1;
      if(owner.startsWith("java/")||owner.startsWith("jdk/")||owner.startsWith("sun/"))return 1;
      if(!classes.containsKey(owner+".class"))return -1;
      var sup=supers.get(owner);
      if(sup==null||sup.equals("java/lang/Object"))return 0;
      owner=sup;
    }
    return -1;
  }
  static void index(ZipFile zip) throws Exception {
    var en=zip.entries();
    while(en.hasMoreElements()){var e=en.nextElement();if(!e.getName().endsWith(".class"))continue;
      if(classes.containsKey(e.getName()))continue;
      byte[] b=zip.getInputStream(e).readAllBytes();classes.put(e.getName(),b);
      var cn=new ClassNode();new ClassReader(b).accept(cn,ClassReader.SKIP_CODE|ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
      var ms=methods.computeIfAbsent(cn.name,k->new HashSet<>());var fs=fields.computeIfAbsent(cn.name,k->new HashSet<>());
      for(var m:cn.methods)ms.add(m.name+m.desc);for(var f:cn.fields)fs.add(f.name);
      if(cn.superName!=null)supers.put(cn.name,cn.superName);
      access.put(cn.name,cn.access);
    }
  }
  public static void main(String[] args) throws Exception {
    try(var zip=new ZipFile(args[0])){index(zip);}
    for(int i=1;i<args.length;i++){try(var zip=new ZipFile(args[i])){index(zip);}catch(Exception ex){}}
    var target=new ArrayList<String>();
    try(var zip=new ZipFile(args[0])){var en=zip.entries();while(en.hasMoreElements()){var e=en.nextElement();if(e.getName().endsWith(".class"))target.add(e.getName());}}
    int missing=0,unknown=0;
    for(var entry:target){
      var cn=new ClassNode();new ClassReader(classes.get(entry)).accept(cn,0);
      for(var m:cn.methods)for(var ins:m.instructions){
        if(ins instanceof MethodInsnNode call){
          if(call.owner.startsWith("aerocore/")){
            int r=resolveMethod(call.owner,call.name,call.desc);
            if(r==0){System.out.println("MISSING METHOD "+call.owner+"."+call.name+call.desc+" <- "+cn.name);missing++;}
            else if(r<0)unknown++;
          }
        }else if(ins instanceof FieldInsnNode f){
          if(f.owner.startsWith("aerocore/")){
            int r=resolveField(f.owner,f.name);
            if(r==0){System.out.println("MISSING FIELD "+f.owner+"."+f.name+" <- "+cn.name);missing++;}
            else if(r<0)unknown++;
          }
        }
      }
    }
    System.out.println("linkage_missing="+missing+" unresolved_external_chain="+unknown+" target_classes="+target.size()+" indexed_classes="+classes.size());
    if(missing>0)System.exit(1);
  }
}

