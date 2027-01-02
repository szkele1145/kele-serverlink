package com.kele.serverlink.system;

import com.kele.serverlink.command.CommandSystem.Context;
import com.kele.serverlink.config.YamlConfig;
import java.nio.file.Files;
import java.util.List;

public class MenuConfigTest {
    public static void main(String[] args) throws Exception {
        var dir = Files.createTempDirectory("kele-menu");
        var path = dir.resolve("config.yml");
        var cfg = new YamlConfig(path);
        String original = YamlConfig.defaultConfigYaml().replace("\n", "\r\n");
        Files.writeString(path, original);
        cfg.reload();
        var menu = new MenuConfig(cfg);
        assert menu.children("").stream().map(MenuConfig.Node::key).toList().containsAll(List.of("Kele","connector","system"));
        assert menu.children("connector.QQ.connection").stream().anyMatch(n -> n.key().equals("onebot") && n.kind()==MenuConfig.Kind.FOLDER);
        var flag = menu.node("system.bound.whitelist_add_with_bound");
        assert "red_concrete".equals(flag.color()) && flag.help().contains("绑定时自动加白名单");
        assert menu.save(flag,"",-1);
        assert !menu.save(flag,"",-1);
        assert Files.readString(dir.resolve("config.yml.bak")).equals(original);
        assert Files.readString(path).equals(original.replace("whitelist_add_with_bound: false    ","whitelist_add_with_bound: true  "));
        cfg.reload();
        assert "lime_concrete".equals(menu.node(flag.path()).color());
        for (String key : List.of("connector.QQ.connection.type","connector.QQ.connection.onebot.mode","system.online_report.theme")) {
            var before = menu.node(key);
            assert before.kind()==MenuConfig.Kind.CHOICE;
            assert menu.save(before,"",-1);
            cfg.reload();
            var after = menu.node(key);
            assert !after.color().equals(before.color()) && after.value().equals(before.next());
            assert menu.save(after,"",-1);
            assert menu.node(key).equals(before);
        }
        for (String key : List.of("connector.QQ.connection.token","connector.Discord.proxy","system.startup_command.commands",
                "connector.QQ.connection.official.secret","connector.QQ.permissions.admin_ids","connector.QQ.chat_templates","unknown")) {
            var node = menu.node(key);
            assert node.kind()==MenuConfig.Kind.LOCKED && node.value()==null : key;
            try { menu.save(node,"abc",-1); throw new AssertionError(key); }
            catch (IllegalArgumentException expected) {}
        }
        List<String> paths = new java.util.ArrayList<>(List.of(""));
        int switches = 0;
        for (int i=0; i<paths.size(); i++) {
            for (var node : menu.children(paths.get(i))) {
                if (node.kind()==MenuConfig.Kind.FOLDER) paths.add(node.path());
                if (node.kind()!=MenuConfig.Kind.SWITCH) continue;
                assert menu.save(node,"",-1) : node.path();
                cfg.reload();
                assert menu.node(node.path()).value().equals(node.next()) : node.path();
                assert menu.save(menu.node(node.path()),"",-1) : node.path();
                switches++;
            }
        }
        assert switches > 40 : switches;
        System.out.println("PASS " + switches + " switches in " + paths.size() + " pages");
        String port = "connector.QQ.connection.port";
        String saved = Files.readString(path);
        for (String value : List.of("-2","65536","0","abc","1.5","NaN","1\n2")) {
            try { menu.save(menu.node(port),value,-1); throw new AssertionError(value); }
            catch (IllegalArgumentException expected) {}
        }
        assert saved.equals(Files.readString(path));
        assert menu.save(menu.node(port),"6700",-1);
        assert menu.save(menu.node("Kele.command_prefix"),"##",-1);
        String group = "connector.QQ.permissions.group_ids";
        for (String key : List.of(group, "system.online_report.daily_groups","system.vote.keywords.yes")) {
            var node = menu.node(key);
            assert node.kind()==MenuConfig.Kind.LIST : node;
            int n = ((List<?>) node.value()).size();
            assert menu.save(node,"00123",-1);
            cfg.reload();
            assert cfg.getStringList(key).get(n).equals("00123");
            assert menu.save(menu.node(key),"QQ:999",n);
            assert cfg.getStringList(key).get(n).equals("QQ:999");
            assert menu.save(menu.node(key),"",n);
            assert node.equals(menu.node(key));
        }
        cfg.reload();
        assert cfg.getString("Kele.command_prefix","").equals("##") && cfg.getInt(port,0)==6700;
        Files.writeString(path,Files.readString(path).replace("port: 6700","port: 6701"));
        assert !menu.save(menu.node(port),"1111",-1);
        assert Files.readString(path).contains("port: 6701");
        cfg.set("system.community.staff_session","QQ:200");
        cfg.set("system.community.approval",true);
        var community = new Community(cfg,dir,(sid,msg)->{});
        var guest = new Context("Game",false,"","uuid","Guest",false);
        var op = new Context("Game",false,"","uuid2","Op",true);
        var member = new Context("QQ",true,"100","1","Member",false);
        community.command(member,"申请","Steve 申请",null);
        community.command(member,"反馈","问题",null);
        assert community.tickets("全部").size()==1;
        String id = community.tickets("待处理").get(0).id();
        community.command(guest,"回复",id+" denied",null);
        assert community.tickets("已回复").isEmpty();
        community.command(op,"回复",id+" investigating",null);
        assert community.tickets("已回复").get(0).answer().equals("investigating");
        community.command(op,"结单",id+" finished",null);
        assert community.tickets("已结单").get(0).closing().equals("finished");
        System.out.println("PASS menu config and tickets");
    }
}
