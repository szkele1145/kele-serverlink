import sys, time
# 模拟 MCDR 插件的输出（走 System.out，会被 ConsoleTee 抓到）
# 通过 jmx 不行 —— 直接向服务器 stdin 写？runServer 的 stdin 是 gradle 的。
# 替代：让测试文件写到服务器日志确认 tee 工作了（看 [控制台] 已接管）
print('injected marker')
