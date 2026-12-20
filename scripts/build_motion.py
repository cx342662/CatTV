"""Build the opt-in ARM64 MPV AAR with FFmpeg n9.0.2 filters and a device benchmark.

The ordinary APK still uses the unmodified Maven artifact. Inputs are pinned to
the exact libmpv/FFmpeg pair tested. No host libraries are linked into Android.
"""
import argparse
import concurrent.futures
import hashlib
import os
from pathlib import Path
import re
import subprocess
import sys
import tarfile
import zipfile

SOURCE_SHA = "8c3850283eb25fa026482078a04051e0be17347b09ef81a0849bec15a96e002e"
AAR_SHA = "20fd972e70d8e73bf8900d911f3ae0eeae354606baeb0fe58caa1a6380e196aa"
FILTERS = "minterpolate scale colorspace format tonemap yadif bwdif".split()
UNITS = """allfilters audio avfilter avfiltergraph buffersink buffersrc colorspace ccfifo
drawutils formats framepool framequeue graphdump graphparser version video pthread
scene_sad vf_minterpolate motion_estimation vf_scale scale_eval framesync vf_colorspace
colorspacedsp vf_format vf_tonemap vf_yadif yadif_common vf_bwdif bwdifdsp""".split()
BIN = "jni/arm64-v8a/"
NATIVE = Path(__file__).resolve().parent / "motion"


def require(condition, msg):
    if not condition:
        raise RuntimeError(msg)


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def configurations(gen):
    # C-only libavfilter. Keep the upstream avutil/swscale libraries and Android ABI.
    names = """HAVE_THREADS HAVE_PTHREADS HAVE_UNISTD_H HAVE_SYS_MMAN_H HAVE_GETTIMEOFDAY
        HAVE_SYS_TIME_H HAVE_FAST_UNALIGNED HAVE_FAST_64BIT HAVE_ATOMICS_NATIVE
        HAVE_STDATOMIC_H HAVE_STDINT_H HAVE_STDDEF_H
        HAVE_LRINT HAVE_LRINTF HAVE_LLRINT HAVE_LLRINTF HAVE_ROUND HAVE_ROUNDF
        HAVE_TRUNC HAVE_TRUNCF HAVE_RINT HAVE_RINTF HAVE_CBRT HAVE_CBRTF HAVE_COPYSIGN
        HAVE_COSF HAVE_EXPF HAVE_EXP2 HAVE_EXP2F HAVE_ISINF HAVE_ISNAN HAVE_ISFINITE
        HAVE_LOG2 HAVE_LOG2F HAVE_LOG10F HAVE_LOG1P HAVE_LOGF HAVE_POWF HAVE_SINF
        HAVE_ERF HAVE_HYPOT HAVE_ATANF HAVE_ATAN2F HAVE_TANF HAVE_ACOSF HAVE_ASINF
        HAVE_CONST_NAN HAVE_ALIGNED_STACK HAVE_PRAGMA_DEPRECATED HAVE_LOCAL_ALIGNED
        HAVE_STRUCT_TIMESPEC
        CONFIG_AVFILTER CONFIG_AVUTIL CONFIG_SWSCALE CONFIG_SCENE_SAD CONFIG_GPL CONFIG_VERSION3
        HAVE_ARPA_INET_H HAVE_NETINET_IN_H HAVE_SCHED_H""".split()
    flags = ' '.join('--enable-filter=' + f for f in FILTERS)
    gen.mkdir(parents=True, exist_ok=True)
    for sub in ('libavutil', 'libavfilter'):
        (gen / sub).mkdir(exist_ok=True)
    conf = '#define FFMPEG_CONFIGURATION "CatTV NDK android-24 aarch64 C-only libavfilter --enable-gpl --enable-version3 --disable-filters '+flags+'"\n'
    conf += '#define FFMPEG_LICENSE "GPL version 3 or later"\n#define CC_IDENT "Android NDK clang"\n#define av_restrict restrict\n#define EXTERN_PREFIX ""\n#define EXTERN_ASM\n'
    conf += ''.join('#define '+s+' 1\n' for s in names)
    conf += '#define CONFIG_MEMORY_POISONING 0\n#define CONFIG_SMALL 0\n#define HAVE_BIGENDIAN 0\n#define HAVE_FAST_CLZ 1\n#define HAVE_FAST_CMOV 1\n#define HAVE_INLINE_ASM 0\n#define HAVE_FAST_FLOAT16 0\n'
    (gen / 'config.h').write_text(conf)
    (gen / 'config_components.h').write_text(''.join('#define CONFIG_'+f.upper()+'_FILTER 1\n' for f in FILTERS))
    (gen / 'libavutil/avconfig.h').write_text('#define AV_HAVE_BIGENDIAN 0\n#define AV_HAVE_FAST_UNALIGNED 1\n')
    (gen / 'libavutil/ffversion.h').write_text('#define FFMPEG_VERSION "n9.0.2-CatTV"\n')
    entries = ['vf_'+f for f in FILTERS]+['asrc_abuffer','vsrc_buffer','asink_abuffer','vsink_buffer']
    (gen / 'libavfilter/filter_list.c').write_text('static const FFFilter * const filter_list[] = {\n'+
        ''.join('    &ff_'+s+',\n' for s in entries)+'    NULL\n};\n')


def main():
    p = argparse.ArgumentParser()
    for arg in ('source','aar','ndk','work'):
        p.add_argument('--'+arg,type=Path,required=True)
    args = p.parse_args()
    require(digest(args.source) == SOURCE_SHA and digest(args.aar) == AAR_SHA, 'Source or AAR hash mismatch')
    work = args.work.resolve()
    work.mkdir(parents=True,exist_ok=True)
    build = work/'obj'
    configurations(build)
    # Only unpack the required headers and source files from the verified archive.
    with tarfile.open(args.source) as tar:
        for member in tar:
            if member.isfile() and member.name.startswith(('ffmpeg-9.0.2/libav','ffmpeg-9.0.2/libsw','ffmpeg-9.0.2/compat/','ffmpeg-9.0.2/COPYING')):
                if member.name.endswith(('.h','.v','.c')) or 'COPYING' in member.name:
                    dest = work/member.name
                    dest.parent.mkdir(parents=True,exist_ok=True)
                    data = tar.extractfile(member).read()
                    if not dest.exists() or dest.read_bytes()!=data:
                        dest.write_bytes(data)
    src = work/'ffmpeg-9.0.2'
    with zipfile.ZipFile(args.aar) as z:
        for lib in ('avutil','swscale','avfilter'):
            file = 'lib'+lib+'.so'
            (build/file).write_bytes(z.read(BIN+file))
    host = {'win32':'windows-x86_64', 'linux':'linux-x86_64','darwin':'darwin-x86_64'}[sys.platform]
    tools = args.ndk.resolve()/'toolchains/llvm/prebuilt'/host/'bin'
    ext = '.exe' if os.name=='nt' else ''
    cc = [tools/('clang'+ext),'--target=aarch64-linux-android24','-std=c17','-O3','-ffunction-sections',
        '-fdata-sections','-ffile-prefix-map='+str(src)+'=.','-fPIC','-fno-strict-aliasing','-DHAVE_AV_CONFIG_H','-D_GNU_SOURCE','-D_FILE_OFFSET_BITS=64',
        '-include','config.h','-I',build,'-I',src,'-Wno-deprecated-declarations','-Werror=implicit-function-declaration']
    def compile_one(unit):
        subprocess.run([*cc,'-c',src/'libavfilter'/(unit+'.c'),'-o',build/(unit+'.o')],check=True)
    with concurrent.futures.ThreadPoolExecutor(6) as pool:
        list(pool.map(compile_one, UNITS))
    vers = (src/'libavfilter/libavfilter.v').read_text().replace('LIBAVFILTER_MAJOR','LIBAVFILTER_12')
    (build/'exports.map').write_text(vers)
    link = [*cc,'-shared','-Wl,--no-undefined,-z,max-page-size=16384,-z,relro,-z,now,--gc-sections,--build-id=sha1,-s']
    out = work/'libavfilter.so'
    subprocess.run([*link,'-Wl,-soname,libavfilter.so','-Wl,--version-script='+str(build/'exports.map'),
        *[build/(unit+'.o') for unit in UNITS],'-L',build,'-lswscale','-lavutil','-lm','-o',out],check=True)

    def defined(path):
        lines = subprocess.check_output([tools/('llvm-nm'+ext),'-D','--defined-only',path],text=True)
        return {line.split()[-1] for line in lines.splitlines() if line.strip()}
    missing=defined(build/'libavfilter.so')-defined(out)
    require(not missing,'Missing public symbols '+repr(missing))
    print('libavfilter',digest(out),out.stat().st_size,'bytes')

    jni = work/'libcattv_motion.so'
    subprocess.run([*link,'-Wl,-soname,libcattv_motion.so',NATIVE/'probe.c',
        '-L',work,'-L',build,'-lavfilter','-lavutil','-lm','-o',jni],check=True)
    # Pin deterministic, uncompressed AAR output. APK compression is applied by AGP.
    archive=work/'mpv-motion.aar'
    with zipfile.ZipFile(args.aar) as orig, zipfile.ZipFile(archive,'w') as z:
        for name in orig.namelist():
            if name.startswith('jni/') and not name.startswith(BIN):
                continue
            if name.endswith('/'):
                continue
            data = out.read_bytes() if name==BIN+out.name else orig.read(name)
            z.writestr(zipfile.ZipInfo(name),data)
        z.writestr(zipfile.ZipInfo(BIN+jni.name),jni.read_bytes())
        z.writestr(zipfile.ZipInfo('assets/licenses/FFmpeg-GPLv3.txt'),(src/'COPYING.GPLv3').read_bytes())
    print('libavfilter AAR',digest(archive))


if __name__ == "__main__": main()
