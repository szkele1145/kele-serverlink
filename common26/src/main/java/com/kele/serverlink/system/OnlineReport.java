package com.kele.serverlink.system;

import java.awt.*;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import javax.imageio.ImageIO;

/** 单线程使用；按服务器本地日期分片，缺样不补零。 */
public final class OnlineReport {
    private final Path dir;
    private final Clock clock;
    private LocalDate cleaned;
    public OnlineReport(Path dir, Clock clock) { this.dir = dir; this.clock = clock; }
    public record Result(byte[] png, String caption) {}
    private record Point(long time, int count) {}
    private LocalDate day(long ms) { return Instant.ofEpochMilli(ms).atZone(clock.getZone()).toLocalDate(); }
    private long midnight(LocalDate d) { return d.atStartOfDay(clock.getZone()).toInstant().toEpochMilli(); }
    private String time(long ms, String pattern) {
        return DateTimeFormatter.ofPattern(pattern).withZone(clock.getZone()).format(Instant.ofEpochMilli(ms));
    }
    public void sample(long ms, Collection<String> ids) throws IOException {
        LocalDate date = day(ms);
        Files.createDirectories(dir);
        if (!date.equals(cleaned)) {
            try (var files = Files.newDirectoryStream(dir, "????-??-??.csv")) {
                for (Path f : files) {
                    try {
                        if (LocalDate.parse(f.getFileName().toString().substring(0,10)).isBefore(date.minusDays(90))) Files.deleteIfExists(f);
                    } catch (DateTimeException ignored) {}
                }
            }
            cleaned = date;
        }
        StringBuilder row = new StringBuilder().append(ms);
        for (String id : new TreeSet<>(ids)) row.append(',').append(UUID.fromString(id));
        Files.writeString(dir.resolve(date + ".csv"), row + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }
    private record Stop(long from, long to) {}
    // 只配对正常停机和下次启动。崩溃、卡顿和关闭采样不算停服。
    public void lifecycle(boolean start, long at) throws IOException {
        Files.createDirectories(dir);
        Path pending = dir.resolve("stopped");
        if (!start) { Files.writeString(pending, Long.toString(at)); return; }
        if (!Files.exists(pending)) return;
        try {
            long from = Long.parseLong(Files.readString(pending).trim());
            if (from < at) Files.writeString(dir.resolve("shutdowns.log"), from+","+at+"\n",
                    StandardOpenOption.CREATE,StandardOpenOption.APPEND);
        } catch (NumberFormatException ignored) {} // 不采用损坏的停服标记
        Files.deleteIfExists(pending);
    }
    private List<Stop> stops(long a,long b) throws IOException {
        List<Stop> result = new ArrayList<>();
        Path history = dir.resolve("shutdowns.log");
        if (Files.exists(history)) try (var reader=Files.newBufferedReader(history)) {
            for (String line; (line=reader.readLine())!=null;) {
                String[] parts=line.split(",");
                if (parts.length!=2) continue;
                try {
                    long l=Math.max(a,Long.parseLong(parts[0])), r=Math.min(b,Long.parseLong(parts[1]));
                    if (r>l) result.add(new Stop(l,r));
                } catch (NumberFormatException ignored) {}
            }
        }
        return result;
    }
    static class Typeface {
        static final Font BASE = load();
        static Font load() {
            try (InputStream input=OnlineReport.class.getResourceAsStream("/keleserverlink/fonts/NotoSansSC.ttf")) {
                if (input!=null) return Font.createFont(Font.TRUETYPE_FONT,input);
            } catch (IOException | FontFormatException ignored) {}
            return new Font("Noto Sans SC",Font.PLAIN,22);
        }
    }
    // 各开服区段独立分桶，样本均值只用于趋势，卡片与峰值位置取原始数据。
    private static void trend(Graphics2D g,List<Point> data,int begin,int end,long a,long b,int step,Color accent) {
        int width=Math.max(1,(int)((b-a)/60000/145));
        Path2D line=new Path2D.Double();
        double first=0,x=0,y=0;
        for (int i=begin;i<end;i+=width) {
            int limit=Math.min(i+width,end);
            double total=0;
            for(int j=i;j<limit;j++) total+=data.get(j).count;
            double t=(data.get(i).time+data.get(limit-1).time)*0.5;
            if(i==begin) t=data.get(i).time;
            else if(limit==end) t=data.get(limit-1).time;
            double nx=112+1220*(t-a)/(b-a), ny=675-80*total/(limit-i)/step;
            if(i==begin) { line.moveTo(nx,ny); first=nx; }
            else { double mid=(x+nx)/2; line.curveTo(mid,y,mid,ny,nx,ny); }
            x=nx; y=ny;
        }
        g.setColor(accent); g.draw(line);
        if(first==x) g.fillOval((int)x-5,(int)y-5,10,10);
        line.lineTo(x,675); line.lineTo(first,675); line.closePath();
        g.setPaint(new GradientPaint(0,350,new Color(21,197,166,135),0,675,new Color(21,197,166,10))); g.fill(line);
    }
    private LocalDate parse(String s, LocalDate ref) {
        if (s.length() != 5) return LocalDate.parse(s);
        MonthDay md = MonthDay.parse("--" + s);
        int y = ref.getYear();
        while (!md.isValidYear(y) || md.atYear(y).isAfter(ref)) y--;
        return md.atYear(y);
    }
    long[] range(String query, long now) {
        LocalDate today = day(now);
        String q = query.trim().toLowerCase(Locale.ROOT).replace("小时", "h").replaceFirst("(?<=\\d)天$", "d");
        if (q.isEmpty()) q = "24h";
        long a, b = now + 1;
        if (q.matches("[1-9][0-9]{0,3}[hd]")) {
            int n = Integer.parseInt(q.substring(0,q.length()-1));
            a = now - n * (q.endsWith("h") ? 3600000L : 86400000L);
        } else if (q.equals("今天") || q.equals("today")) a = midnight(today);
        else if (q.equals("昨天") || q.equals("yesterday")) { a = midnight(today.minusDays(1)); b = midnight(today); }
        else {
            String[] parts = q.split("\\s+");
            if (parts.length > 2) throw new IllegalArgumentException();
            LocalDate last = parse(parts[parts.length-1],today);
            a = midnight(parse(parts[0],last));
            if (last.isAfter(today)) throw new IllegalArgumentException();
            b = Math.min(b,midnight(last.plusDays(1)));
        }
        if (a >= b || a < midnight(today.minusDays(90)) || b-a > 90*86400000L+3600001L) throw new IllegalArgumentException();
        return new long[]{a,b};
    }
    public Result render(String query, String name, boolean dark, boolean en, String prefix) throws IOException {
        long[] bounds;
        try { bounds = range(query,clock.millis()); }
        catch (DateTimeException | IllegalArgumentException e) {
            return new Result(null, (en ? "Use up to 90 days: " : "请选择最近 90 天内的时段，例如：") + prefix + (en ? "chart 6h / today / yesterday / 7d / 12-20 12-25" : "在线统计 6h、今天、昨天、7d 或 12-20 12-25"));
        }
        long a = bounds[0], b = bounds[1];
        List<Point> points = new ArrayList<>();
        Set<String> unique = new HashSet<>();
        for (LocalDate d=day(a); !d.isAfter(day(b-1)); d=d.plusDays(1)) {
            Path file = dir.resolve(d + ".csv");
            if (!Files.isRegularFile(file)) continue;
            try (BufferedReader r = Files.newBufferedReader(file)) {
                for (String line; (line=r.readLine())!=null;) {
                    try {
                        int split = line.indexOf(',');
                        long t = Long.parseLong(split<0 ? line : line.substring(0,split));
                        if (t<a || t>=b) continue;
                        String[] row = line.split(",",-1);
                        for (int i=1;i<row.length;i++) UUID.fromString(row[i]);
                        for (int i=1;i<row.length;i++) unique.add(row[i]);
                        points.add(new Point(t,row.length-1));
                    } catch (IllegalArgumentException ignored) {} // 跳过异常关机留下的残行
                }
            }
        }
        List<Stop> down=stops(a,b);
        String downtime="";
        if (!down.isEmpty()) {
            Stop recent=down.get(down.size()-1);
            String fmt=day(recent.from).equals(day(recent.to))?"HH:mm":"MM-dd HH:mm";
            downtime=(en?"Shutdown ":"关服 ")+time(recent.from,fmt)+" — "+time(recent.to,fmt);
            if (down.size()>1) downtime+="  ("+down.size()+(en?" periods)":" 段，显示最近一次)");
        }
        if (points.isEmpty() && down.isEmpty()) return new Result(null,en ? "No samples. Try again in one minute or choose another period." : "这段时间没有记录。首次启用请等一分钟，或换个时段再试。");
        points.sort(Comparator.comparingLong(Point::time));
        boolean empty=points.isEmpty();
        Point peak = empty ? new Point(a,0) : Collections.max(points,Comparator.comparingInt(Point::count));
        Point last = empty ? peak : points.get(points.size()-1);
        String span = time(a,"MM-dd HH:mm")+"  —  "+time(b-1,"MM-dd HH:mm")+"  "+clock.getZone();
        String[] labels = en ? new String[]{"Latest","Peak","Average","Unique"} : new String[]{"最近采样","最高在线","平均在线","独立玩家"};
        String[] values = {""+last.count,""+peak.count,String.format(Locale.ROOT,"%.1f",points.stream().mapToInt(Point::count).average().orElse(0)),""+unique.size()};
        if(empty) Arrays.fill(values,"—");
        String caption = name+" · "+(en ? "Online players" : "在线统计")+"\n"+span+"\n";
        for (int i=0;i<4;i++) caption += labels[i]+" "+values[i]+(i<2 && !empty ? " ("+time(i==0?last.time:peak.time,"MM-dd HH:mm")+")" : "")+(i==1?"\n":"  ");
        if(!down.isEmpty()) caption+="\n"+downtime;
        try {
            BufferedImage image = new BufferedImage(1440,800,BufferedImage.TYPE_INT_RGB);
            Graphics2D g = image.createGraphics();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
                Color ink=new Color(dark?0xe7f2ff:0x142843), muted=new Color(dark?0xa1b7d2:0x536984), accent=new Color(dark?0x49dfc4:0x008679);
                g.setColor(new Color(dark?0x101b30:0xf2f6fc)); g.fillRect(0,0,1440,800);
                boolean latin=en || Typeface.BASE.canDisplayUpTo("在线统计")!=-1;
                if (latin) labels=new String[]{"Latest","Peak","Average","Unique"};
                g.setColor(ink); g.setFont(Typeface.BASE.deriveFont(1,42f));
                g.drawString(name.substring(0,Math.min(20,name.length()))+ (latin?"  /  Online players":"  /  在线人数"),65,72);
                g.setColor(muted); g.setFont(Typeface.BASE.deriveFont(0,24f)); g.drawString(span,66,115);
                for(int i=0;i<4;i++) {
                    int x=65+i*332;
                    g.setColor(new Color(dark?0x1b2b46:0xffffff)); g.fillRoundRect(x,150,310,150,24,24);
                    g.setColor(muted); g.setFont(Typeface.BASE.deriveFont(0,23f)); g.drawString(labels[i],x+22,188);
                    g.setFont(Typeface.BASE.deriveFont(1,46f)); g.setColor(i==1?accent:ink); g.drawString(values[i],x+22,244);
                    if(i<2 && !empty){g.setFont(Typeface.BASE.deriveFont(0,21f));g.drawString(time(i==0?last.time:peak.time,"MM-dd HH:mm"),x+22,278);}
                }
                int step=Math.max(1,(peak.count+3)/4);
                g.setFont(Typeface.BASE.deriveFont(0,21f));
                for(int i=0;i<=4;i++) {
                    int y=675-i*80;
                    g.setColor(new Color(dark?0x30405a:0xd7e1ef)); g.drawLine(112,y,1332,y);
                    g.setColor(muted); g.drawString(""+i*step,35,y+7);
                    String tick=time(a+(b-a-1)*i/4,b-a>86400001L?"MM-dd HH:mm":"HH:mm");
                    g.drawString(tick,112+305*i-g.getFontMetrics().stringWidth(tick)/2,719);
                }
                Color amber=new Color(dark?0xffbf75:0xad5100);
                for(Stop stop:down) {
                    int l=112+(int)(1220.0*(stop.from-a)/(b-a)),r=112+(int)(1220.0*(stop.to-a)/(b-a));
                    g.setColor(new Color(245,156,62,50));g.fillRect(l,355,Math.max(3,r-l),320);
                    g.setColor(amber);g.fillRect(l,354,Math.max(3,r-l),4);
                    String label=latin?"Offline":"关服";
                    int w=g.getFontMetrics().stringWidth(label);
                    if(r-l>w+6) g.drawString(label,(l+r-w)/2,515);
                }
                g.setStroke(new BasicStroke(4f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
                int k=0;
                for(int i=0;i<points.size();) {
                    int begin=i++;
                    while(i<points.size()) {
                        long prev=points.get(i-1).time, next=points.get(i).time;
                        while(k<down.size() && down.get(k).to<=prev) k++;
                        if(next-prev>=95000 || (k<down.size() && down.get(k).from<next)) break;
                        i++;
                    }
                    trend(g,points,begin,i,a,b,step,accent);
                }
                if(!empty) {
                    int px=112+(int)(1220.0*(peak.time-a)/(b-a)),py=675-80*peak.count/step;
                    g.setColor(accent);g.fillOval(px-7,py-7,14,14);
                    g.drawString((latin?"Peak ":"峰值 ")+peak.count,Math.min(px+12,1200),py-9);
                }
                g.setColor(muted);g.drawString(points.size()+(latin?" samples   /   Average trend   /   Blanks: no data":" 次采样    /    均值趋势    /    空白表示无记录"),65,772);
                g.setColor(amber);g.drawString(downtime,1370-g.getFontMetrics().stringWidth(downtime),772);
            } finally { g.dispose(); }
            var out=new ByteArrayOutputStream(); ImageIO.write(image,"png",out); return new Result(out.toByteArray(),caption);
        } catch (LinkageError | java.awt.AWTError | RuntimeException | IOException unavailable) { return new Result(null,caption); }
    }
}
