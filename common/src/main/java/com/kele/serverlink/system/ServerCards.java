package com.kele.serverlink.system;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import javax.imageio.ImageIO;

/** 所有文件和绘图操作由统计线程串行执行。 */
public final class ServerCards {
    private static volatile boolean verified;
    public static synchronized String diagnose() {
        if(verified) return null;
        try(var in=ServerCards.class.getResourceAsStream("/keleserverlink/fonts/NotoSansSC.ttf")) {
            if(in==null || OnlineReport.Typeface.BASE.canDisplayUpTo("在线人数性能统计关服")!=-1) return "请检查模组内置字体是否完整";
            var sample=card("ServerLink",List.of("在线统计"),true,null);
            if(sample.png()==null || ImageIO.read(new ByteArrayInputStream(sample.png()))==null) return "PNG 渲染失败，请检查 Java 字体组件";
            verified=true;
            return null;
        } catch(IOException | AWTError e) { return "字体读取或 PNG 解码失败"; }
    }
    private final Path folder;
    private final OnlineReport report;
    private final Map<String,Long> first=new HashMap<>(), last=new HashMap<>();
    private LocalDate cleaned;
    public ServerCards(Path folder, OnlineReport report) { this.folder=folder; this.report=report; }
    private boolean loaded;
    private void loadVisits() throws IOException {
        if(loaded) return;
        Files.createDirectories(folder);
        Path f=folder.resolve("visits.tsv");
        if (first.isEmpty() && Files.exists(f)) try(var lines=Files.newBufferedReader(f)) {
            for(String line;(line=lines.readLine())!=null;) {
                String[] parts=line.split("\t");
                if(parts.length==2) try {
                    long t=Long.parseLong(parts[1]); first.putIfAbsent(parts[0],t); last.put(parts[0],t);
                } catch(NumberFormatException ignored) {}
            }
        }
        loaded=true;
    }
    public void visit(String player,long time) throws IOException {
        if(!player.matches("[A-Za-z0-9_.-]{1,40}"))return;
        loadVisits();
        Path f=folder.resolve("visits.tsv");
        String key=player.toLowerCase(Locale.ROOT);
        Files.writeString(f,key+"\t"+time+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
        first.putIfAbsent(key,time); last.put(key,time);
    }
    private static String date(long t) {
        return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(t));
    }
    public OnlineReport.Result profile(String player,long seconds,int deaths,int messages,boolean online,boolean dark,boolean en) throws IOException {
        loadVisits();
        String key=player.toLowerCase(Locale.ROOT);
        String since=first.containsKey(key)?date(first.get(key)):"—";
        String seen=last.containsKey(key)?date(last.get(key)):"—";
        return card(player+"   /   "+(online?(en?"Online":"在线"):(en?"Offline":"离线")),List.of(
            (en?"Play time  ":"累计在线  ")+seconds/3600+" h  "+seconds/60%60+" min",
            (en?"Deaths  ":"死亡次数  ")+deaths+"     /     "+(en?"Messages  ":"聊天消息  ")+messages,
            (en?"First recorded  ":"首次记录  ")+since,(en?"Last event  ":"最近上下线  ")+seen),dark,skin(player));
    }
    public Path skin(String name) {
        if(!name.matches("[A-Za-z0-9_-]{1,40}")) return null;
        return folder.resolveSibling("skins").resolve(name+".png");
    }
    public static OnlineReport.Result card(String title,List<String> rows,boolean dark,Path icon,List<Path> faces) {
        return draw(title,rows,dark,icon,faces);
    }
    private static void head(Graphics2D g,Path file,int x,int y,int size) throws IOException {
        if(file==null || !Files.isRegularFile(file) || Files.size(file)>1048576)return;
        BufferedImage skin=ImageIO.read(file.toFile());
        if(skin==null)return;
        if(skin.getWidth()==64 && (skin.getHeight()==64 || skin.getHeight()==32)) {
            g.drawImage(skin,x,y,x+size,y+size,8,8,16,16,null);
            g.drawImage(skin,x,y,x+size,y+size,40,8,48,16,null);
        } else g.drawImage(skin,x,y,size,size,null);
    }
    public OnlineReport.Result week(LocalDate monday,String name,boolean dark,boolean en) throws IOException {
        loadVisits();
        long from=monday.minusWeeks(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
        long to=monday.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
        long newcomers=first.values().stream().filter(t->t>=from && t<to).count();
        long[] minutes=new long[2];int peak=0;int[] samples=new int[2];
        List<Set<String>> active=List.of(new HashSet<>(),new HashSet<>());
        for(int d=1;d<=14;d++) {
            Path file=folder.resolve(monday.minusDays(d)+".csv");if(!Files.isRegularFile(file))continue;
            int w=(d-1)/7;
            try(var reader=Files.newBufferedReader(file)) {
                for(String line;(line=reader.readLine())!=null;) try {
                    String[] row=line.split(",",-1);Long.parseLong(row[0]);
                    for(int j=1;j<row.length;j++)UUID.fromString(row[j]);
                    for(int j=1;j<row.length;j++)active.get(w).add(row[j]);
                    minutes[w]+=row.length-1;samples[w]++;if(w==0)peak=Math.max(peak,row.length-1);
                }catch(IllegalArgumentException ignored){}
            }
        }
        if(samples[0]==0)return new OnlineReport.Result(null,en?"No samples for last week.":"上周暂无记录，试试查询最近 7 天。");
        String delta=samples[1]==0 || active.get(1).isEmpty()?"—":String.format(Locale.ROOT,"%+.1f%%",100.0*active.get(0).size()/active.get(1).size()-100);
        return card(name+(en?" / Weekly":" / 上周报告"),List.of(monday.minusWeeks(1)+"  —  "+monday.minusDays(1),
            (en?"Unique players  ":"活跃玩家  ")+active.get(0).size()+(en?"    Change  ":"    环比  ")+delta,
            (en?"First recorded  ":"首次记录玩家  ")+newcomers+(en?"    Peak  ":"    最高在线  ")+peak,
            (en?"Estimated player hours  ":"估算总人时  ")+String.format(Locale.ROOT,"%.1f",minutes[0]/60.0),
            (en?"Samples (last / prior week)  ":"采样数（上周 / 前一周）  ")+samples[0]+" / "+samples[1]),dark,null);
    }
    public void sample(long t,double tps,double ms,long used) throws IOException {
        if(ms<=0 || !Double.isFinite(ms) || !Double.isFinite(tps)) return;
        Files.createDirectories(folder);
        LocalDate d=Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate();
        if(!d.equals(cleaned)) {
            try(var paths=Files.newDirectoryStream(folder,"perf-????-??-??.csv")) {
                for(Path p:paths) try {
                    if(LocalDate.parse(p.getFileName().toString().substring(5,15)).isBefore(d.minusDays(90))) Files.deleteIfExists(p);
                } catch(DateTimeException ignored) {}
            }
            cleaned=d;
        }
        Files.writeString(folder.resolve("perf-"+d+".csv"),t+","+tps+","+ms+","+used+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
    }
    public OnlineReport.Result performance(String range,String server,boolean dark,boolean en) throws IOException {
        long[] r;
        try { r=report.range(range,System.currentTimeMillis()); }
        catch(IllegalArgumentException|DateTimeException e) { return new OnlineReport.Result(null,en?"Try 6h, 24h or 7d":"时段示例：6h、今天、昨天、7d"); }
        List<double[]> points=new ArrayList<>();
        LocalDate end=Instant.ofEpochMilli(r[1]-1).atZone(ZoneId.systemDefault()).toLocalDate();
        for(LocalDate d=Instant.ofEpochMilli(r[0]).atZone(ZoneId.systemDefault()).toLocalDate();!d.isAfter(end);d=d.plusDays(1)) {
            Path f=folder.resolve("perf-"+d+".csv"); if(!Files.isRegularFile(f)) continue;
            try(var reader=Files.newBufferedReader(f)) {
                for(String line;(line=reader.readLine())!=null;) try {
                    String[] cols=line.split(","); if(cols.length!=4) continue;
                    double[] v=Arrays.stream(cols).mapToDouble(Double::parseDouble).toArray();
                    if(v[0]>=r[0] && v[0]<r[1] && Arrays.stream(v).allMatch(Double::isFinite)) points.add(v);
                } catch(NumberFormatException ignored) {}
            }
        }
        if(points.isEmpty()) return new OnlineReport.Result(null,en?"No samples yet. Try again in a minute.":"该时段暂无性能采样，请稍后重试或换个时段。");
        String[] labels={"","TPS","MSPT",en?"Heap (MiB)":"堆内存 (MiB)"};
        List<String> rows=new ArrayList<>();
        for(int i=1;i<=3;i++) {
            int col=i; var stats=points.stream().mapToDouble(v->v[col]).summaryStatistics();
            rows.add(String.format(Locale.ROOT,en?"%s   avg %.1f   min %.1f   max %.1f":"%s   平均 %.1f   最低 %.1f   最高 %.1f",labels[i],stats.getAverage(),stats.getMin(),stats.getMax()));
        }
        String title=server+(en?" / Performance":" / 性能趋势");
        String span=date(r[0])+"  —  "+date(r[1]-1);
        String text=title+"\n"+span+"\n"+String.join("\n",rows);
        try {
            BufferedImage img=new BufferedImage(1320,870,BufferedImage.TYPE_INT_RGB); Graphics2D g=img.createGraphics();
            try {
                setup(g,dark,title);g.drawString(span,55,119);
                for(int col=1;col<=3;col++) {
                    int c=col,y=165+220*(col-1);
                    g.setColor(new Color(dark?0xe1eafa:0x213357));g.drawString(rows.get(col-1),55,y);
                    double max=col==1?20:Math.max(1,points.stream().mapToDouble(v->v[c]).max().orElse(1));
                    g.setColor(new Color(dark?0x34435a:0xc7d4df));g.drawLine(55,y+162,1265,y+162);
                    g.setColor(new Color(dark?0x4bdfbc:0x007865));g.setStroke(new BasicStroke(3));
                    int px=0,py=0;double prev=0;
                    for(double[] v:points) {
                        int x=55+(int)(1210*(v[0]-r[0])/(r[1]-r[0])),yy=y+162-(int)(134*v[col]/max);
                        if(prev>0 && v[0]-prev<95000) g.drawLine(px,py,x,yy);else g.fillOval(x-3,yy-3,6,6);
                        px=x;py=yy;prev=v[0];
                    }
                }
                for(int i=0;i<=4;i++) {String label=date(r[0]+(r[1]-1-r[0])*i/4).substring(5);g.drawString(label,55+i*252,825);}
            } finally {g.dispose();}
            return png(img,text);
        } catch(IOException|RuntimeException|LinkageError|AWTError e) {return new OnlineReport.Result(null,text);}
    }
    private static void setup(Graphics2D g,boolean dark,String title) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(dark?0x101b30:0xf2f6fc));g.fillRect(0,0,1320,1000);
        g.setColor(new Color(dark?0x4bdfbc:0x007865));g.setFont(OnlineReport.Typeface.BASE.deriveFont(Font.BOLD,42f));
        g.drawString(title,55,70);g.setFont(OnlineReport.Typeface.BASE.deriveFont(25f));
    }
    private static OnlineReport.Result png(BufferedImage img,String text) throws IOException {
        var out=new ByteArrayOutputStream();ImageIO.write(img,"png",out);return new OnlineReport.Result(out.toByteArray(),text);
    }
    public static OnlineReport.Result card(String title,List<String> rows,boolean dark,Path icon) {
        return draw(title,rows,dark,icon,List.of());
    }
    private static OnlineReport.Result draw(String title,List<String> rows,boolean dark,Path icon,List<Path> faces) {
        String text=title+"\n"+String.join("\n",rows);
        try {
            BufferedImage img=new BufferedImage(1320,150+rows.size()*90+(faces.isEmpty()?0:80),BufferedImage.TYPE_INT_RGB);Graphics2D g=img.createGraphics();
            try {
                setup(g,dark,title);
                if(icon!=null && Files.isRegularFile(icon)) try {
                    if(icon.endsWith("server-icon.png"))g.drawImage(ImageIO.read(icon.toFile()),1190,18,80,80,null);
                    else head(g,icon,1190,18,80);
                } catch(IOException ignored) {}
                g.setFont(OnlineReport.Typeface.BASE.deriveFont(30f));
                int y=110;
                for(String row:rows) {
                    g.setColor(new Color(dark?0x1b2b46:0xffffff));g.fillRoundRect(48,y,1224,74,20,20);
                    g.setColor(new Color(dark?0xe1eafa:0x213357));
                    if(g.getFontMetrics().stringWidth(row)>1160) {
                        while(row.length()>1 && g.getFontMetrics().stringWidth(row)>1110) row=row.substring(0,row.length()-1);
                        row+="…";
                    }
                    g.drawString(row,74,y+48); y+=90;
                }
                int x=55;
                for(Path face:faces)try {head(g,face,x,y,64);x+=76;if(x>1200)break;}catch(IOException ignored){}
            } finally {g.dispose();}
            return png(img,text);
        } catch(IOException|RuntimeException|LinkageError|AWTError e) {return new OnlineReport.Result(null,text);}
    }
}
