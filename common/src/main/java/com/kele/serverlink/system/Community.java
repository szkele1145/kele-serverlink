package com.kele.serverlink.system;

import com.kele.serverlink.config.YamlConfig;
import com.kele.serverlink.command.CommandSystem.Context;
import java.nio.file.*;
import java.io.*;
import java.util.*;
import java.util.function.*;
import java.time.*;

/** 工单、申请按来源会话隔离；多服使用管理员显式指定的可信共享目录。 */
public final class Community {
    private final YamlConfig cfg;
    private final Path dir;
    private final BiConsumer<String,String> notify;
    private final Map<String,Long> offsets=new HashMap<>();
    private final long started=System.currentTimeMillis();
    private long heartbeat;
    public Community(YamlConfig cfg,Path dir,BiConsumer<String,String> notify) {
        this.cfg=cfg;this.dir=dir;this.notify=notify;
    }
    private String option(String key){return cfg.getString("system.community."+key,"").trim();}
    private static String clean(String text){return text.replaceAll("[\\p{Cntrl}§]"," ").replace("@","＠").replace("[CQ:","［CQ:");}
    private void save(Path file,Properties data) throws IOException {
        Files.createDirectories(file.getParent());
        Path tmp=Files.createTempFile(file.getParent(),"request-",".tmp");
        try {
            try(var out=Files.newOutputStream(tmp)){ data.store(out,null); }
            Files.move(tmp,file,StandardCopyOption.REPLACE_EXISTING);
        } finally {Files.deleteIfExists(tmp);}
    }
    private Properties load(Path f) throws IOException {
        Properties p=new Properties();try(var in=Files.newInputStream(f)){p.load(in);}return p;
    }
    public interface Approval { boolean approve(String account,String name); }
    public synchronized String command(Context ctx,String sub,String args,Approval approval) {
        String prefix=cfg.getCommandPrefix();
        String query="Game".equals(ctx.platform)?"/keleticket ":prefix+"工单 ";
        String sid=ctx.platform+":"+ctx.groupId;
        String staff=option("staff_session");
        boolean admin=ctx.isAdmin && ctx.isGroup && sid.equals(staff);
        String owner=ctx.platform+":"+ctx.userId;
        try {
            if(sub.equals("全服状态")) return status();
            if(!ctx.isGroup) return "请在已授权群或频道内使用。";
            if(sub.equals("申请") || sub.equals("反馈") || sub.equals("举报")) {
                boolean apply=sub.equals("申请");
                if(staff.isBlank()) return "尚未设置管理群 system.community.staff_session";
                if(apply && !cfg.getBoolean("system.community.approval",false)) return "未启用审批，请使用 "+prefix+"绑定 Steve";
                if(apply && !staff.startsWith(ctx.platform+":")) return "请在与审核群相同的平台申请。";
                if(args.isBlank() || args.length()>300) return apply?prefix+"申请 Steve 申请理由":"请填写 1–300 字内容，不要包含密码等隐私信息。";
                String name=args.split("\\s+",2)[0];
                if(apply && !name.matches("[a-zA-Z0-9_]{3,16}")) return "请输入有效 Java 玩家名，例如："+prefix+"申请 Steve 建筑生存";
                Files.createDirectories(dir);
                int open=0;
                try(var files=Files.newDirectoryStream(dir,"*.properties")) {
                    for(Path f:files) {
                        var q=load(f);
                        if(owner.equals(q.getProperty("owner")) && "待处理".equals(q.getProperty("state"))) {
                            if(apply && "申请".equals(q.getProperty("kind"))) return "已有待审核申请："+q.getProperty("id");
                            if(++open>=5) return "已有 5 条待处理记录，请等待管理员回复。";
                        }
                    }
                }
                String id=UUID.randomUUID().toString().substring(0,12).replace("-","");
                Properties q=new Properties();q.setProperty("id",id);q.setProperty("kind",sub);q.setProperty("owner",owner);
                q.setProperty("source",sid);q.setProperty("body",clean(args));q.setProperty("name",name);q.setProperty("state","待处理");
                save(dir.resolve(id+".properties"),q);
                notify.accept(staff,sub+" "+id+" · "+owner+" · "+clean(ctx.displayName==null?"":ctx.displayName)+"\n"+clean(args)+"\n"+prefix+(apply?"通过 "+id+" 或 "+prefix+"拒绝 "+id:"回复 "+id+" 内容"));
                return "已登记 "+id+"，查询："+query+id;
            }
            String[] parts=args.split("\\s+",2);String id=parts[0];
            if(!id.matches("[a-f0-9]{11}")) return prefix+"工单 编号（提交后获得）";
            Path file=dir.resolve(id+".properties");if(!Files.exists(file)) return "未找到记录。";
            Properties q=load(file);
            if(sub.equals("工单")) {
                if(!admin && !(owner.equals(q.getProperty("owner")) && sid.equals(q.getProperty("source")))) return "仅提交者在原群或审核管理员可以查询。";
                return id+" · "+q.getProperty("kind")+" · "+q.getProperty("state")+"\n"+q.getProperty("body")+"\n"+q.getProperty("answer","");
            }
            if(!admin) return "请由指定管理群的管理员处理。";
            if(!"待处理".equals(q.getProperty("state"))) return "该记录已处理。";
            boolean apply="申请".equals(q.getProperty("kind"));
            if(apply && !sub.equals("通过") && !sub.equals("拒绝")) return "申请请使用通过或拒绝。";
            if(!apply && !sub.equals("回复") && !sub.equals("结单")) return "工单请使用回复或结单。";
            if(sub.equals("回复") && parts.length<2) return prefix+"回复 "+id+" 内容";
            if(args.length()>350) return "回复过长，请控制在 300 字以内。";
            if(sub.equals("通过")) {
                if(!cfg.getBoolean("system.community.approval",false) || !q.getProperty("owner").startsWith(ctx.platform+":")) return "审核已关闭或平台不一致。";
                if(!approval.approve(q.getProperty("owner").split(":",2)[1],q.getProperty("name"))) return "操作未完成，请检查绑定冲突、名额及白名单配置。";
            }
            q.setProperty("state",sub.equals("回复")?"已回复":"已"+sub);
            if(parts.length>1) q.setProperty("answer",clean(parts[1]));
            save(file,q);
            notify.accept(q.getProperty("source"),id+" · "+q.getProperty("state")+"，查询："+(q.getProperty("source").startsWith("Game:")?"/keleticket ":prefix+"工单 ")+id);
            return "已处理："+id;
        } catch(Exception e) { return "操作失败，请检查目录权限与配置。"; }
    }
    private Path shared(){
        String path=option("shared_dir"),id=option("server_id");
        if(path.isEmpty() || !id.matches("[a-zA-Z0-9_-]{1,32}")) return null;
        Path root=Path.of(path);return root.isAbsolute()?root.normalize():null;
    }
    public void chat(String sender,String message) throws IOException {
        Path folder=shared();if(folder==null || message.isBlank() || message.startsWith("/")) return;
        String line=clean(sender)+" > "+clean(message);if(line.length()>500)line=line.substring(0,500);
        Files.createDirectories(folder);
        Files.writeString(folder.resolve(option("server_id")+".chat"),System.currentTimeMillis()+"\t"+line+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
    }
    public void tick(int online,Consumer<String> receive) throws IOException {
        Path folder=shared();if(folder==null) return;
        Files.createDirectories(folder);String self=option("server_id");long now=System.currentTimeMillis();
        if(now-heartbeat>=10000) {
            heartbeat=now;Files.writeString(folder.resolve(self+".status"),now+","+online);
            Path own=folder.resolve(self+".chat");
            if(Files.isRegularFile(own) && Files.size(own)>2097152) Files.writeString(own,"");
        }
        try(var files=Files.newDirectoryStream(folder,"*.chat")) {
            for(Path file:files) {
                String id=file.getFileName().toString().replaceFirst("\\.chat$","");
                if(id.equals(self) || !id.matches("[a-zA-Z0-9_-]{1,32}"))continue;
                try(var reader=new RandomAccessFile(file.toFile(),"r")) {
                    long pos=offsets.getOrDefault(file.toString(),0L);reader.seek(pos>reader.length()?0:pos);
                    int count=0;
                    for(String row;count++<200 && (row=reader.readLine())!=null;) {
                        String[] part=new String(row.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1),java.nio.charset.StandardCharsets.UTF_8).split("\t",2);
                        if(part.length==2 && part[0].matches("[0-9]{13}")) {
                            long time=Long.parseLong(part[0]);
                            if(time>=started && now-time<15000 && time<=now+2000) receive.accept("["+id+"] "+clean(part[1]));
                        }
                    }
                    offsets.put(file.toString(),reader.getFilePointer());
                }
            }
        }
    }
    private String status() throws IOException {
        Path folder=shared();if(folder==null || !Files.isDirectory(folder)) return "请先配置 shared_dir 和独立的 server_id。";
        StringBuilder b=new StringBuilder("全服状态");
        try(var files=Files.newDirectoryStream(folder,"*.status")) {
            for(Path file:files) {
                String[] row=Files.readString(file).split(",");if(row.length!=2 || !row[0].matches("[0-9]{13}") || !row[1].matches("[0-9]+"))continue;
                b.append("\n").append(file.getFileName().toString().replace(".status","")).append(" · ").append(System.currentTimeMillis()-Long.parseLong(row[0])<35000?row[1]+" 人":"离线或连接中断");
            }
        }
        return b.toString();
    }
}
