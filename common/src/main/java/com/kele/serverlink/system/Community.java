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
        Path dest=file.toAbsolutePath();
        if(Files.isSymbolicLink(dest)) dest=dest.toRealPath();
        Files.createDirectories(dest.getParent());
        Path tmp=Files.createTempFile(dest.getParent(),"request-",".tmp");
        try {
            try(var out=Files.newOutputStream(tmp)){ data.store(out,null); }
            try(var ch=java.nio.channels.FileChannel.open(tmp,StandardOpenOption.WRITE)){
                ch.force(true);
            }
            try {
                Files.move(tmp,dest,StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch(java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(tmp,dest,StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {Files.deleteIfExists(tmp);}
    }
    private void notifyQuietly(String target,String text){
        try { notify.accept(target,text); } catch(Exception ignored) {
            // 记录已落盘，通知失败不能让用户以为提交/处理失败而重复操作。
        }
    }
    private Properties load(Path f) throws IOException {
        Properties p=new Properties();try(var in=Files.newInputStream(f)){p.load(in);}return p;
    }
    record Entry(String id,String kind,String state,long created,String sender,String body,String answer,String closing,String owner) {}
    private record Inbox(List<Entry> rows,int skipped) {}

    // 原有群聊列表包含入服申请。游戏内工单页只列反馈与举报。
    synchronized List<Entry> tickets(String filter) throws IOException {
        return scan(filter,true).rows();
    }

    /** 玩家菜单：只列本人提交的反馈/举报/工单，owner 形如 Game:<uuid>。 */
    synchronized List<Entry> mine(String owner) throws IOException {
        List<Entry> rows=new ArrayList<>();
        for(Entry e:scan("全部",true).rows()) if(owner.equals(e.owner())) rows.add(e);
        return rows;
    }

    private Inbox scan(String filter,boolean ticketsOnly) throws IOException {
        List<Entry> rows=new ArrayList<>();int skipped=0;
        if(Files.isDirectory(dir)) try(var files=Files.newDirectoryStream(dir,"*.properties")) {
            for(Path file:files) try {
                Properties q=load(file);
                String id=q.getProperty("id",""),state=q.getProperty("state",""),kind=q.getProperty("kind","");
                if(!id.matches("[a-f0-9]{11}") || !file.getFileName().toString().equals(id+".properties") || state.isBlank() || kind.isBlank()){skipped++;continue;}
                if(!filter.equals("全部") && !filter.equals(state)) continue;
                if(ticketsOnly && !kind.equals("反馈") && !kind.equals("举报") && !kind.equals("工单")) continue;
                long created=q.containsKey("created")?Long.parseLong(q.getProperty("created")):Files.getLastModifiedTime(file).toMillis();
                rows.add(new Entry(id,kind,state,created,q.getProperty("sender",""),q.getProperty("body",""),
                        q.getProperty("answer",""),q.getProperty("closing",""),q.getProperty("owner","")));
            } catch(IOException|IllegalArgumentException badRecord){skipped++;}
        }
        rows.sort(Comparator.comparingLong(Entry::created).reversed().thenComparing(Entry::id));
        return new Inbox(rows,skipped);
    }

    private String inbox(String args,String prefix) throws IOException {
        String[] parts=args.split("\\s+");
        String filter=parts[0].isEmpty() || parts[0].equals("列表") ? "待处理" : parts[0];
        String help=prefix+"工单 列表 [页码] · "+prefix+"工单 已回复 · "+prefix+"工单 已结单 · "+prefix+"工单 全部";
        if(!Set.of("待处理","已回复","已结单","全部").contains(filter) || parts.length>2 ||
                (parts.length==2 && !parts[1].matches("[1-9][0-9]{0,6}"))) return help;
        int page=parts.length==2?Integer.parseInt(parts[1]):1;
        var result=scan(filter,false);
        var rows=result.rows();
        int skipped=result.skipped();
        int pages=Math.max(1,(rows.size()+4)/5);
        if(page>pages) return "页码超出范围，共 "+pages+" 页。";
        var format=java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault());
        StringBuilder out=new StringBuilder("管理工单 · "+filter+" · "+rows.size()+" 条 · "+page+"/"+pages);
        for(int i=(page-1)*5;i<Math.min(page*5,rows.size());i++) {
            Entry row=rows.get(i);
            out.append("\n").append(row.id()).append(" · ").append(row.kind()).append(" · ").append(row.state()).append(" · ").append(format.format(Instant.ofEpochMilli(row.created())));
        }
        if(skipped>0) out.append("\n有 ").append(skipped).append(" 条异常记录未列出，请检查存储目录。");
        if(page<pages) out.append("\n下一页：").append(prefix).append("工单 ").append(filter).append(" ").append(page+1);
        return out+"\n详情："+prefix+"工单 编号\n"+help;
    }
    public interface Approval { boolean approve(String account,String name); }
    public synchronized String command(Context ctx,String sub,String args,Approval approval) {
        String prefix=cfg.getCommandPrefix();
        String query="Game".equals(ctx.platform)?"/keleticket ":prefix+"工单 ";
        String sid=ctx.platform+":"+ctx.groupId;
        String staff=option("staff_session");
        // 未设置管理群时降级为本地模式：工单照常登记到本地，管理员
        // （admin_ids 个人名单或游戏内 OP）在任意已授权群/游戏内即可处理，
        // 不再因为没绑管理群而拦截反馈与举报。
        boolean localMode = staff.isBlank();
        boolean gameAdmin = ctx.isAdmin && !ctx.isGroup && "Game".equals(ctx.platform)
                && (sub.equals("回复") || sub.equals("结单") || sub.equals("通过")
                    || sub.equals("拒绝") || sub.equals("工单"));
        boolean admin = gameAdmin || (ctx.isAdmin && ctx.isGroup
                && (localMode || sid.equals(staff)));
        String owner=ctx.platform+":"+ctx.userId;
        try {
            if(sub.equals("全服状态")) return status();
            if(!ctx.isGroup && !gameAdmin) return "请在已授权群或频道内使用。";
            args=args.trim();
            if(sub.equals("工单") && !args.matches("[a-f0-9]{11}")) {
                if(admin) return inbox(args,prefix);
                return "请使用 "+query+"编号 查询本人提交的记录。列表仅限管理员查看。";
            }
            if(sub.equals("申请") || sub.equals("反馈") || sub.equals("举报") || sub.equals("新建工单")) {
                String kind=sub.equals("新建工单")?"工单":sub;
                boolean apply=sub.equals("申请");
                if(apply && !cfg.getBoolean("system.community.approval",false)) return "未启用审批，请使用 "+prefix+"绑定 Steve";
                if(apply && !localMode && !staff.startsWith(ctx.platform+":")) return "请在与审核群相同的平台申请。";
                if(args.isBlank() || args.length()>300) return apply?prefix+"申请 Steve 申请理由":"请填写 1–300 字内容，不要包含密码等隐私信息。";
                String name=args.split("\\s+",2)[0];
                if(apply && !name.matches("[a-zA-Z0-9_]{3,16}")) return "请输入有效 Java 玩家名，例如："+prefix+"申请 Steve 建筑生存";
                Files.createDirectories(dir);
                int open=0;
                try(var files=Files.newDirectoryStream(dir,"*.properties")) {
                    for(Path f:files) {
                        // 与列表一致：单条格式损坏的历史记录不应阻断所有玩家提交。
                        // 目录权限或 I/O 错误仍交给外层处理，避免漏算正常记录。
                        Properties q;
                        try { q=load(f); }
                        catch(IllegalArgumentException malformed) { continue; }
                        if(owner.equals(q.getProperty("owner")) && "待处理".equals(q.getProperty("state"))) {
                            if(apply && "申请".equals(q.getProperty("kind"))) return "已有待审核申请："+q.getProperty("id");
                            if(++open>=5) return "已有 5 条待处理记录，请等待管理员回复。";
                        }
                    }
                }
                String id;
                do { id=UUID.randomUUID().toString().substring(0,12).replace("-","");
                } while(Files.exists(dir.resolve(id+".properties")));
                Properties q=new Properties();q.setProperty("id",id);q.setProperty("kind",kind);q.setProperty("owner",owner);
                q.setProperty("created",Long.toString(System.currentTimeMillis()));
                q.setProperty("sender",clean(ctx.displayName==null?"":ctx.displayName));
                q.setProperty("source",sid);q.setProperty("body",clean(args));q.setProperty("name",name);q.setProperty("state","待处理");
                save(dir.resolve(id+".properties"),q);
                if(!localMode) notifyQuietly(staff,kind+" "+id+" · "+owner+" · "+clean(ctx.displayName==null?"":ctx.displayName)+"\n"+clean(args)+"\n"+prefix+(apply?"通过 "+id+" 或 "+prefix+"拒绝 "+id:"工单回复 "+id+" 内容 或 "+prefix+"工单结单 "+id)+"\n待处理："+prefix+"工单 列表");
                return "已登记 "+id+"，查询："+query+id;
            }
            String[] parts=args.split("\\s+",2);String id=parts[0];
            if(!id.matches("[a-f0-9]{11}")) return prefix+"工单 编号（提交后获得）";
            Path file=dir.resolve(id+".properties");if(!Files.exists(file)) return "未找到记录。";
            Properties q=load(file);
            if(sub.equals("工单")) {
                if(!admin && !(owner.equals(q.getProperty("owner")) && sid.equals(q.getProperty("source")))) return "仅提交者在原群或审核管理员可以查询。";
                String details=id+" · "+q.getProperty("kind")+" · "+q.getProperty("state")+"\n"+q.getProperty("body");
                if(q.containsKey("answer")) details+="\n回复："+q.getProperty("answer");
                if(q.containsKey("closing")) details+="\n结单说明："+q.getProperty("closing");
                if(admin) {
                    details+="\n提交者："+q.getProperty("sender","")+" · "+q.getProperty("owner");
                    if("待处理".equals(q.getProperty("state"))) details+="\n"+prefix+("申请".equals(q.getProperty("kind"))?"通过 "+id+" 或 "+prefix+"拒绝 "+id:"工单回复 "+id+" 内容 或 "+prefix+"工单结单 "+id);
                    if("已回复".equals(q.getProperty("state"))) details+="\n"+prefix+"工单结单 "+id+" [说明]";
                }
                return details;
            }
            if(!admin) return "请由管理员处理（游戏内可用管理菜单查看工单）。";
            if("处理中".equals(q.getProperty("state"))) return "该申请已落盘为处理中，审批结果未知；为防重复审批不会再次执行，请核对绑定与白名单后手工处理记录 "+id+"。";
            if(!"待处理".equals(q.getProperty("state")) && !(sub.equals("结单") && "已回复".equals(q.getProperty("state")))) return "该记录已处理。";
            boolean apply="申请".equals(q.getProperty("kind"));
            if(apply && !sub.equals("通过") && !sub.equals("拒绝")) return "申请请使用通过或拒绝。";
            if(!apply && !sub.equals("回复") && !sub.equals("结单")) return "工单请使用回复或结单。";
            if(sub.equals("回复") && parts.length<2) return prefix+"工单回复 "+id+" 内容";
            if(parts.length>1 && parts[1].length()>300) return "处理说明过长，请控制在 300 字以内。";
            if(sub.equals("通过")) {
                if(!cfg.getBoolean("system.community.approval",false) || !q.getProperty("owner").startsWith(ctx.platform+":")) return "审核已关闭或平台不一致。";
                // 先落盘认领再执行绑定/加白副作用：之后无论保存失败还是
                // 进程崩溃，重试都不会重复审批（状态停在处理中待人工核对）。
                q.setProperty("state","处理中");
                q.setProperty("decision","通过");
                q.setProperty("claimed_at",Long.toString(System.currentTimeMillis()));
                save(file,q);
                boolean approved;
                try {
                    approved=approval.approve(q.getProperty("owner").split(":",2)[1],q.getProperty("name"));
                } catch(Exception e) {
                    // 结果未知：保持处理中，不自动重试副作用。
                    return "审批执行异常，结果未知；记录已停在处理中，请核对绑定与白名单后手工处理 "+id+"。";
                }
                if(!approved) {
                    q.setProperty("state","待处理");
                    q.remove("decision");q.remove("claimed_at");
                    save(file,q);
                    return "操作未完成，请检查绑定冲突、名额及白名单配置。";
                }
                q.remove("decision");q.remove("claimed_at");
            }
            q.setProperty("state",sub.equals("回复")?"已回复":"已"+sub);
            if(parts.length>1) q.setProperty(sub.equals("结单")?"closing":"answer",clean(parts[1]));
            save(file,q);
            notifyQuietly(q.getProperty("source"),id+" · "+q.getProperty("state")+"，查询："+(q.getProperty("source").startsWith("Game:")?"/keleticket ":prefix+"工单 ")+id);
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
        Path folder=shared();if(folder==null || !Files.isDirectory(folder)) return "多服互联还没开启：需要在配置文件里填好多服共享目录，并给本服起一个不重复的英文代号。";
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
