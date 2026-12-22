#coding=utf-8
#!/usr/bin/python
import os
import hashlib
import tempfile
import requests
from importlib.util import spec_from_file_location, module_from_spec
from urllib import parse
import json
import sys
import crypto_protocol_dh
sys.dont_write_bytecode = True

PLUGIN_DOWNLOAD_TIMEOUT = 20
PLUGIN_MAX_BYTES = 8 * 1024 * 1024

def createFile(file_path):
    if os.path.exists(file_path) is False:
        os.makedirs(file_path)

def redirectResponse(tUrl, maxRedirects=5):
    for _ in range(maxRedirects + 1):
        scheme = parse.urlsplit(tUrl).scheme
        if scheme not in ('http', 'https'):
            raise ValueError('Unsupported Python plugin scheme')
        rsp = requests.get(tUrl, allow_redirects=False, stream=True, timeout=PLUGIN_DOWNLOAD_TIMEOUT)
        if not rsp.is_redirect:
            return rsp
        with rsp:
            tUrl = parse.urljoin(tUrl, rsp.headers['Location'])
            if scheme == 'https' and parse.urlsplit(tUrl).scheme != 'https':
                raise ValueError('Insecure Python plugin redirect')
    raise ValueError('Too many Python plugin redirects')

def downloadFile(name,url):
    # A failed transfer must never execute the previous site's same-named file.
    tmp = None
    try:
        with redirectResponse(url) as rsp:
            if rsp.status_code != 200:
                raise ValueError('Python plugin HTTP %d' % rsp.status_code)
            with tempfile.NamedTemporaryFile(dir=os.path.dirname(name), delete=False) as f:
                tmp = f.name
                for chunk in rsp.iter_content(65536):
                    if f.tell() + len(chunk) > PLUGIN_MAX_BYTES:
                        raise ValueError('Python plugin too large')
                    f.write(chunk)
                if not f.tell():
                    raise ValueError('Empty Python plugin')
        os.replace(tmp, name)
        tmp = None
    finally:
        if tmp is not None:
            os.unlink(tmp)

def downloadPlugin(basePath,url):
    createFile(basePath)
    parts = parse.urlsplit(url)
    name = os.path.basename(parts.path).split('.')[0]
    if not name:
        raise ValueError('Missing Python plugin name')
    if parts.scheme == 'file':
        pyName = parse.unquote(url.split('?', 1)[0].split('#', 1)[0][7:])
    else:
        directory = os.path.join(basePath, hashlib.sha256(url.encode()).hexdigest())
        os.makedirs(directory, exist_ok=True)
        pyName = os.path.join(directory, name + '.py')
        downloadFile(pyName,url)
    sPath = gParam['SpiderPath']
    if sPath.get(name) != pyName:
        gParam['SpiderList'].pop(name, None)
    sPath[name] = pyName
    sParam = gParam['SpiderParam']
    paramList = parse.parse_qs(parse.urlparse(url).query).get('extend')
    if paramList == None:
        paramList = ['']
    sParam[name] = paramList[0]
    return pyName

def registerPluginAlias(alias,fileName):
    if alias == None or alias == '':
        return
    name = os.path.basename(fileName).split('.')[0]
    sPath = gParam['SpiderPath']
    sPath[alias] = fileName
    sParam = gParam['SpiderParam']
    sParam[alias] = sParam[name] if name in sParam.keys() else ''

def loadFromDisk(fileName):
    name = os.path.basename(fileName).split('.')[0]
    spList = gParam['SpiderList']
    # 2026-09-12 改用 PEP 451 加载。原 SourceFileLoader(...).load_module() 有两个问题:
    #   ① 该 API 在 CPython 3.12 已被移除(Chaquopy 可用 3.10~3.14,一旦升版本 Python 源会全线加载失败);
    #   ② 它会复用 sys.modules 里同一个 module 字典并重执行源码 —— 同文件被多源引用时模块级全局状态互相覆盖。
    # 现在每次加载都得到全新的 module 对象(命名空间隔离),并登记进 sys.modules 以保留 `import <名字>` 语义。
    spec = spec_from_file_location(name, fileName)
    module = module_from_spec(spec)
    previous = sys.modules.get(name)
    sys.modules[name] = module
    try:
        spec.loader.exec_module(module)
        sp = module.Spider()
    except BaseException:
        if previous is None:
            sys.modules.pop(name, None)
        else:
            sys.modules[name] = previous
        raise
    spList[name] = sp
    return spList[name]

def str2json(content):
    return json.loads(content)

def getDependenceList(ru):
    get_dependence = getattr(ru, 'getDependence', None)
    if callable(get_dependence):
        result = get_dependence()
        return result if result is not None else []
    return []

def setExtendInfo(ru, extend):
    setter = getattr(ru, 'setExtendInfo', None)
    if callable(setter):
        setter(extend)
    else:
        setattr(ru, 'extend', extend)

gParam = {
    "SpiderList":{},
    "SpiderPath":{},
    "SpiderParam":{}
}

def getDependence(ru):
    return getDependenceList(ru)

def getName(ru):
    method = getattr(ru, 'getName', None)
    name = method() if callable(method) else None
    return name or getattr(ru, 'siteKey', '')

def _optional_last(method, *args):
    # Inspect before invoking: a TypeError inside a plugin must not execute it twice.
    from inspect import signature
    try:
        parameters = signature(method)
    except (TypeError, ValueError):
        return method(*args)
    try:
        parameters.bind(*args)
    except TypeError:
        parameters.bind(*args[:-1])
        return method(*args[:-1])
    return method(*args)

def init(ru,extend=''):
    spoList = []
    spList = gParam['SpiderList']
    sPath = gParam['SpiderPath']
    sParam = gParam['SpiderParam']
    for key in getDependenceList(ru):
        sp = None
        if key in spList.keys():
            sp = spList[key]
        elif key in sPath.keys():
            sp = loadFromDisk(sPath[key])
        if sp != None:
            setExtendInfo(sp, sParam[key])
            spoList.append(sp)
    setExtendInfo(ru, extend)
    _optional_last(ru.init, spoList if spoList else extend)

def encodeSpiderResult(result):
    if isinstance(result, bytes):
        result = result.decode('utf-8-sig')
    if isinstance(result, str):
        text = result.lstrip('\ufeff').strip()
        parsed = json.loads(text)
        if not isinstance(parsed, (dict, list)):
            raise ValueError('Spider JSON response must be an object or array')
        return text
    return json.dumps(result, ensure_ascii=False)

def homeContent(ru,filter):
    result = ru.homeContent(filter)
    formatJo = encodeSpiderResult(result)
    return formatJo

def homeVideoContent(ru):
    result = ru.homeVideoContent()
    formatJo = encodeSpiderResult(result)
    return formatJo

def categoryContent(ru,tid, pg, filter, extend):
    result = ru.categoryContent(tid, pg, filter, str2json(extend))
    formatJo = encodeSpiderResult(result)
    return formatJo

def detailContent(ru,array):
    result = ru.detailContent(str2json(array))
    formatJo = encodeSpiderResult(result)
    return formatJo

def playerContent(ru,flag,id,vipFlags):
    result = ru.playerContent(flag,id,str2json(vipFlags))
    formatJo = encodeSpiderResult(result)
    return formatJo

def liveContent(ru,url):
    result = _optional_last(ru.liveContent, url)
    if isinstance(result, bytes):
        return result.decode('utf-8-sig')
    if isinstance(result, str):
        return result
    if isinstance(result, (dict, list)):
        return encodeSpiderResult(result)
    raise ValueError('Unsupported live response type')

def searchContent(ru,key,quick,pg='1'):
    result = _optional_last(ru.searchContent, key, quick, pg)
    formatJo = encodeSpiderResult(result)
    return formatJo

def localProxy(ru,param):
    method = getattr(ru, 'localProxy', None)
    if not callable(method):
        method = getattr(ru, 'proxy', None)
    if callable(method):
        return method(str2json(param))

def destroy(ru):
    try:
        cleanup = getattr(ru, 'destroy', None)
        if callable(cleanup):
            cleanup()
    finally:
        for key, instance in list(gParam['SpiderList'].items()):
            if instance is ru:
                del gParam['SpiderList'][key]
                module = sys.modules.get(key)
                if module is not None and getattr(module, 'Spider', None) is type(ru):
                    del sys.modules[key]

def run():
    pass

if __name__ == '__main__':
    run()
