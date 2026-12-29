# -*- coding: utf-8 -*-
"""取件码识别准确率回归：通过 ProbeReceiver 广播喂语料，对照 logcat 结果判分。

用法: python tools/acc_test.py [serial]
"""
import subprocess
import sys
import time
import re

SERIAL = sys.argv[1] if len(sys.argv) > 1 else 'emulator-5554'
PKG = 'com.takegai.fastcode'
TAG = 'FastCodeScreen'


def adb(*args, timeout=30):
    cmd = ['adb', '-s', SERIAL] + list(args)
    r = subprocess.run(cmd, capture_output=True, timeout=timeout)
    return r.stdout.decode('utf-8', errors='replace')


def norm(codes):
    """比对前统一：去空格括号；47-29-61 与 472961 视为同一个码。"""
    out = set()
    for c in codes or []:
        c = c.strip()
        if not c:
            continue
        out.add(c.replace('-', '').replace(' ', ''))
    return out


# name, feed 参数(dict), 期望码列表（空=不应提取到任何码）
SMS_CASES = [
    ('菜鸟横杠码',
     {'feed': '【菜鸟】您有包裹待取，取件码 8-4-2035，地址：幸福驿站', 'sender': '1069012345'},
     ['8-4-2035']),
    ('丰巢空格分段码',
     {'feed': '【丰巢智能柜】您的包裹已存入3号柜，取件码 47 29 61，请于今日22:00前取件',
      'sender': '1069002345'},
     ['47-29-61', '472961']),
    ('中通横杠码',
     {'feed': '【中通快递】您的快递已存放至菜鸟驿站，请凭取件码 3-2-1088 前往领取',
      'sender': '1069023456'},
     ['3-2-1088']),
    ('一条短信多码',
     {'feed': '【菜鸟】今日到件3件，取件码 1-1-1111、2-2-2222、3-3-3333，请尽快领取',
      'sender': '1069012345'},
     ['1-1-1111', '2-2-2222', '3-3-3333']),
    ('京东六位纯数字',
     {'feed': '【京东快递】您的包裹已存放至京东派自提柜，取件码：583716，有效期3天',
      'sender': '1069034567'},
     ['583716']),
    ('顺丰运单号干扰',
     {'feed': '【顺丰速运】您的快件已存入丰巢智能柜，运单号SF1368912345678，取件码654321',
      'sender': '95338'},
     ['654321']),
    ('字母横杠码',
     {'feed': '【韵达快递】凭取件码A12-305到妈妈驿站3号架取件', 'sender': '1069056789'},
     ['A12-305']),
    ('手机号干扰',
     {'feed': '【菜鸟】取件码 5-3-7712，如有问题联系张师傅 13812345678', 'sender': '1069012345'},
     ['5-3-7712']),
    ('时间干扰',
     {'feed': '【丰巢】取件码 9-9-1234，请于22:00前取件，超时将收取占用费',
      'sender': '1069002345'},
     ['9-9-1234']),
    ('六位纯数字带标签',
     {'feed': '【快递侠】您的取件码是 482913，请及时取件', 'sender': '1069067890'},
     ['482913']),
    ('负例-验证码',
     {'feed': '【支付宝】您的验证码是 826451，10分钟内有效，切勿泄露给他人',
      'sender': '95188'},
     []),
    ('负例-运营商',
     {'feed': '【中国移动】尊敬的客户，您本月流量已使用80%，回复TD退订',
      'sender': '10086'},
     []),
    ('负例-状态通知',
     {'feed': '【淘宝】您的包裹已由驿站代收，请留意取件提醒', 'sender': '1069078901'},
     []),
    ('负例-广告',
     {'feed': '【拼多多】新客专享0元购，全场包邮，点击链接立即抢购', 'sender': '1069089012'},
     []),
    ('负例-天气',
     {'feed': '【墨迹天气】北京今天晴，气温25℃，适宜户外活动', 'sender': '1069090123'},
     []),
    ('对抗-验证码有效期',
     {'feed': '【美团】验证码 526381，有效期 10 分钟，如非本人操作请忽略',
      'sender': '1069101234'},
     []),
    ('对抗-陷阱陷阱',
     {'feed': '取件前请登录App查看，勿将验证码 583716 告知他人', 'sender': '1069112345'},
     []),
    ('对抗-尾号干扰',
     {'feed': '【菜鸟】取件码 5-3-7712，尾号 0951 的用户请到 2 号柜', 'sender': '1069012345'},
     ['5-3-7712']),
    ('对抗-订单号干扰',
     {'feed': '【京东】取件码 6-2-5588，订单号 2019081234567890', 'sender': '1069034567'},
     ['6-2-5588']),
    ('对抗-丰巢空格加时间',
     {'feed': '【丰巢】取件码 33 44 55，今日 22:00 前取件', 'sender': '1069002345'},
     ['33-44-55']),
    ('对抗-占用费干扰',
     {'feed': '【丰巢】取件码 8-4-2035，超过 3 天每天收取 1 元占用费', 'sender': '1069002345'},
     ['8-4-2035']),
    ('对抗-银行动态密码',
     {'feed': '【工商银行】您的动态密码 736251，请勿转发给任何人', 'sender': '95588'},
     []),
    ('取件码后四位',
     {'feed': '【菜鸟】请凭取件码后四位 8848 到 12 号柜取件', 'sender': '1069012345'},
     ['8848']),
    ('开柜码四位数',
     {'feed': '【丰巢】开柜码 8848，请到 12 号柜取件', 'sender': '1069002345'},
     ['8848']),
    ('外卖取餐码',
     {'feed': '【美团外卖】您的订单已到，取餐码 5862，凭码取餐', 'sender': '1069112345'},
     ['5862']),
    ('提货码字母横杠',
     {'feed': '【京东】包裹已到店，提货码 A-3301，请在营业时间内取货', 'sender': '1069034567'},
     ['A-3301']),
    ('自提码六位数',
     {'feed': '【顺丰】您的包裹已存入自提柜，自提码 335566', 'sender': '95338'},
     ['335566']),
    ('超长三段码',
     {'feed': '【菜鸟】取件码 12-34-56789，请尽快领取', 'sender': '1069012345'},
     ['12-34-56789']),
    ('无标签横杠码',
     {'feed': '【中通】您的包裹已到驿站，凭 8-6-9374 优先取件', 'sender': '1069023456'},
     ['8-6-9374']),
    ('码后四位手机尾号',
     {'feed': '【菜鸟】请输入手机后四位 6688 取件', 'sender': '1069012345'},
     ['6688']),
    ('过期时间干扰',
     {'feed': '【丰巢】取件码 4-2-7013，过期时间 2025/11/30', 'sender': '1069002345'},
     ['4-2-7013']),
    ('负例-全同数字',
     {'feed': '【菜鸟】取件码 888888，请尽快领取', 'sender': '1069012345'},
     []),
    ('负例-淘口令假码',
     {'feed': '复制这条信息￥8-4-2035￥打开淘宝领券', 'sender': '1069012345'},
     []),
    ('负例-英文验证码正文',
     {'feed': 'Your verification code is 363984. Do not share it with anyone.',
      'sender': '1069001122'},
     []),
    ('负例-英文裸code句子',
     {'feed': 'Your code is 482913, valid for 10 minutes.', 'sender': '1069001123'},
     []),
    ('英文取件码-code is',
     {'feed': 'Your pickup code is 7-3-2255 for parcel locker 12', 'sender': '1069001124'},
     ['7-3-2255']),
    ('英文取件码-Pickup code',
     {'feed': '【SF Express】Your parcel is ready. Pickup code: 4521', 'sender': '95338'},
     ['4521']),
]

SCREEN_CASES = [
    ('驿站待取列表',
     {'screen_feed': '菜鸟驿站 待取件 2\n中通 取件码 8-4-2035 张三 138****5678\n'
                     '圆通 取件码 2-6-3310 李四 139****1234'},
     ['8-4-2035', '2-6-3310']),
    ('淘宝待取带运单号',
     {'screen_feed': '待取快递\n包裹1 中通快递 运单号 781234567890 取件码 6-2-5588\n'
                     '包裹2 圆通快递 运单号 YT4321987654321 取件码 4-1-2201'},
     ['6-2-5588', '4-1-2201']),
    ('柜机大码屏',
     {'screen_feed': '丰巢智能柜\n请输入取件码\n8-4-2035'},
     ['8-4-2035']),
    ('负例-订单页',
     {'screen_feed': '我的订单 全部 待付款 待收货 已签收 退款售后'},
     []),
    ('拼多多行码',
     {'screen_feed': '取件码\n583716\n凭码到驿站取件'},
     ['583716']),
    ('开放时间干扰',
     {'screen_feed': '驿站小贴士：每日 8:00-22:00 开放\n取件码 3-2-1088\n次日 9:00-20:00'},
     ['3-2-1088']),
    ('有效期干扰读屏版',
     {'screen_feed': '京东快递\n取件码：583716\n有效期3天，请尽快取件'},
     ['583716']),
    ('拼多多自提码竖排',
     {'screen_feed': '自提码\n335566\n凭码取件'},
     ['335566']),
    ('大码在上标签在下',
     {'screen_feed': '8-6-9374\n菜鸟驿站 幸福路店\n请凭码取件'},
     ['8-6-9374']),
    ('短信列混屏',
     {'screen_feed': '【TapTap】363984（验证码用于登录）\n菜鸟驿站 取件码 2-5-6677'},
     ['2-5-6677']),
    ('卡片带电话掩码',
     {'screen_feed': '取件码 6-2-5588 张三 138****5678\n取件码 3-1-4419 李四 139****8899'},
     ['6-2-5588', '3-1-4419']),
    ('英文验证码混屏',
     {'screen_feed': 'Your code is 363984\n菜鸟驿站 取件码 2-5-6677'},
     ['2-5-6677']),
    ('英文取件读屏',
     {'screen_feed': 'Parcel ready\nPickup code: 4521\nLocker 12'},
     ['4521']),
]


def gsm7_pack(text):
    """GSM 03.38 7-bit 打包（ASCII 子集），返回 (bytes, septet数)"""
    bits = []
    for ch in text:
        v = ord(ch) & 0x7F
        bits += [(v >> k) & 1 for k in range(7)]
    # 补齐到 octet 边界：GSM 规范里最后一个 octet 的空位填 0，
    # 否则最后一个 septet 的低位会被截掉（正文尾字符会坏）
    n_oct = (len(bits) + 7) // 8
    bits += [0] * (n_oct * 8 - len(bits))
    out = bytearray()
    for i in range(0, n_oct * 8, 8):
        b = 0
        for k in range(8):
            b |= bits[i + k] << k
        out.append(b)
    return bytes(out), len(text)


def make_sms_pdu(sender, body):
    """构造 SMS-DELIVER PDU（无 SCA 前缀），供探针 sms_pdu 指令喂实时接收器"""
    ud, udl = gsm7_pack(body)
    digits = [c for c in sender if c.isdigit()]
    addr = []
    for i in range(0, len(digits) - 1, 2):
        addr.append(digits[i + 1] + digits[i])
    if len(digits) % 2:
        addr.append('F' + digits[-1])
    pdu = ('00'                     # SCA 长度=0：Android 的 createFromPdu 要求带中心地址字段
           + '04'                   # TP-MTI=DELIVER, MMS=1
           + '%02X' % len(digits)   # OA 数字个数
           + '81'                   # OA 类型：unknown/ISDN
           + ''.join(addr)
           + '00'                   # TP-PID
           + '00'                   # TP-DCS：GSM 7-bit
           + '62101021000000'       # TP-SCTS（时间戳，值不重要）
           + '%02X' % udl
           + ud.hex().upper())
    return pdu


REALTIME_CASES = [
    ('实时-横杠码入库',
     make_sms_pdu('1069012345', 'Cainiao parcel, pickup code 5-7-8123, cabin 2'),
     ['5-7-8123']),
    ('实时-验证码不抓',
     make_sms_pdu('1069023456', 'TapTap: your code is 363984, do not share'),
     []),
]


def run_realtime(name, pdu, expected):
    adb('logcat', '-c')
    args = ['shell', 'am', 'broadcast', '-a', PKG + '.PROBE', '-p', PKG,
            '--es', 'sms_pdu', pdu]
    adb(*args)
    time.sleep(2.5)
    log = adb('logcat', '-d', '-t', '60')
    line = None
    for mm in re.finditer(r'auto: sms hit (\[[^\]]*\])', log):
        line = mm
    if 'sms realtime hit' not in log:
        return None, '接收器未触发'
    if line is None:
        return [], '接收了但没抽出码'
    return re.findall(r'[0-9A-Za-z\-]+', line.group(1)), line.group(1)


def run_case(name, extras, expected):
    args = ['shell', 'am', 'broadcast', '-a', PKG + '.PROBE', '-p', PKG]
    for k, v in extras.items():
        if isinstance(v, int):
            args += ['--ei', k, str(v)]
        else:
            # adb 把多个 argv 直接用空格拼进设备命令行，不加引号的话
            # 正文会在第一个空格处被设备 shell 截断
            args += ['--es', k, '"' + v + '"']
    adb(*args)
    time.sleep(2.0)
    log = adb('logcat', '-d', '-t', '80')
    if 'feed' in extras:
        m = re.findall(r'probe: feed found=(\[[^\]]*\]|null)|probe: feed done rr=null', log)
        line = None
        for mm in re.finditer(r'probe: feed (found=(\[[^\]]*\])|done rr=null)', log):
            line = mm
        if line is None:
            return None, '无日志'
        if 'rr=null' in line.group(0):
            return [], 'rr=null(拦截)'
        got = re.findall(r'"?([0-9A-Za-z\-]+)"?', line.group(2))
        return got, line.group(2)
    else:
        line = None
        for mm in re.finditer(r'probe: screen_feed found=(\[[^\]]*\])', log):
            line = mm
        if line is None:
            return None, '无日志'
        got = re.findall(r'[0-9A-Za-z\-]+', line.group(1))
        return got, line.group(1)


def main():
    adb('logcat', '-c')
    sms_pass = sms_total = 0
    print('====== 短信链路 (extractAll) ======')
    for name, extras, exp in SMS_CASES:
        got, raw = run_case(name, extras, exp)
        ok = got is not None and norm(got) == norm(exp)
        if ok:
            sms_pass += 1
        sms_total += 1
        mark = 'PASS' if ok else 'FAIL'
        print('%s  %-14s 期望=%-28s 实际=%s' % (mark, name, str(exp), raw))

    print('====== 实时接收链路 (SmsReceiver PDU) ======')
    rt_pass = rt_total = 0
    for name, pdu, exp in REALTIME_CASES:
        got, raw = run_realtime(name, pdu, exp)
        ok = got is not None and norm(got) == norm(exp)
        if ok:
            rt_pass += 1
        rt_total += 1
        mark = 'PASS' if ok else 'FAIL'
        print('%s  %-14s 期望=%-24s 实际=%s' % (mark, name, str(exp), raw))

    print('====== 读屏链路 (extractScreenAll) ======')
    scr_pass = scr_total = 0
    for name, extras, exp in SCREEN_CASES:
        got, raw = run_case(name, extras, exp)
        ok = got is not None and norm(got) == norm(exp)
        if ok:
            scr_pass += 1
        scr_total += 1
        mark = 'PASS' if ok else 'FAIL'
        print('%s  %-14s 期望=%-28s 实际=%s' % (mark, name, str(exp), raw))

    print('====== 汇总 ======')
    print('短信: %d/%d   实时: %d/%d   读屏: %d/%d   总: %d/%d' %
          (sms_pass, sms_total, rt_pass, rt_total, scr_pass, scr_total,
           sms_pass + rt_pass + scr_pass,
           sms_total + rt_total + scr_total))


if __name__ == '__main__':
    main()

