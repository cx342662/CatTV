// SPDX-License-Identifier: GPL-3.0-or-later
// Linked against the same libavfilter as MPV. No media or network I/O.
#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <time.h>
#include <libavfilter/avfilter.h>
#include <libavfilter/version.h>
#include <libavutil/version.h>
#include <libavfilter/buffersink.h>
#include <libavfilter/buffersrc.h>
#include <libavutil/frame.h>
#include <libavutil/avutil.h>

static int64_t monotonic_us(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t)ts.tv_sec * 1000000 + ts.tv_nsec / 1000;
}

static int bench(int w, int h, int fps) {
    if (!((w == 640 && h == 360) || (w == 960 && h == 540)) ||
        (fps != 48 && fps != 60)) return 0;
    if (avfilter_version() != LIBAVFILTER_VERSION_INT || avutil_version() != LIBAVUTIL_VERSION_INT) return 0;
    const char *names[] = {"buffer","buffersink","minterpolate","format","scale","tonemap","colorspace","yadif","bwdif"};
    for (unsigned i=0; i<sizeof(names)/sizeof(*names); i++) {
        if (!avfilter_get_by_name(names[i])) return 0;
    }
    int result = 0, count = 0, changed = 0;
    int64_t last = -1;
    AVFilterGraph *g = avfilter_graph_alloc();
    AVFrame *input = av_frame_alloc(), *output = av_frame_alloc();
    AVFilterContext *source = NULL, *motion = NULL, *sink = NULL;
    if (!g || !input || !output) goto end;
    g->nb_threads = 1;
    char source_args[160], motion_args[200];
    snprintf(source_args, sizeof(source_args),
             "video_size=%dx%d:pix_fmt=yuv420p:time_base=1/%d:frame_rate=%d:pixel_aspect=1/1",w,h,fps/2,fps/2);
    snprintf(motion_args,sizeof(motion_args),
             "fps=%d:mi_mode=mci:mc_mode=obmc:me_mode=bilat:me=epzs:mb_size=16:search_param=16:scd=fdiff",fps);
    if (avfilter_graph_create_filter(&source,avfilter_get_by_name("buffer"),"in",source_args,NULL,g)<0 ||
        avfilter_graph_create_filter(&motion,avfilter_get_by_name("minterpolate"),"mci",motion_args,NULL,g)<0 ||
        avfilter_graph_create_filter(&sink,avfilter_get_by_name("buffersink"),"out",NULL,NULL,g)<0 ||
        avfilter_link(source,0,motion,0)<0 || avfilter_link(motion,0,sink,0)<0 ||
        avfilter_graph_config(g,NULL)<0) goto end;
    AVRational tb = av_buffersink_get_time_base(sink);
    if (tb.den != tb.num * fps) goto end;
    int64_t started = monotonic_us();
    for (int n=0; n<14; n++) {
        // Move a textured field in 4-pixel steps. The middle frame should
        // contain samples distinct from both endpoints, not just extra PTS.
        input->width=w;
        input->height=h;
        input->format=AV_PIX_FMT_YUV420P;
        input->pts=n;
        input->duration=1;
        if (av_frame_get_buffer(input,32)<0) goto end;
        for (int y=0; y<h; y++) {
            uint8_t *p = input->data[0]+y*input->linesize[0];
            for (int x=0; x<w; x++) {
                int u = x+4*n;
                p[x] = 16+((u*7+y*3+((u/23)^(y/13))*11)%216);
            }
        }
        for (int i=1; i<=2; i++) {
            for (int y=0; y<h/2; y++) memset(input->data[i]+y*input->linesize[i],128,w/2);
        }
        if (av_buffersrc_add_frame_flags(source,input,0)<0) goto end;
        for (;;) {
            int rc=av_buffersink_get_frame(sink,output);
            if (rc==AVERROR(EAGAIN)) break;
            if (rc<0 || output->pts != last+1) goto end;
            last=output->pts;
            count++;
            if (last%2) {
                int x=w/2, y=h/2;
                int value=output->data[0][y*output->linesize[0]+x];
                int differs=1;
                for (int offset=-2; offset<=2; offset+=4) {
                    int u=x+2*(int)last+offset;
                    if (value==16+((u*7+y*3+((u/23)^(y/13))*11)%216)) differs=0;
                }
                changed+=differs;
            }
            av_frame_unref(output);
        }
        if (monotonic_us()-started>800000) goto end;
    }
    int64_t elapsed = monotonic_us()-started;
    if (count >= 21 && changed >= 5 && elapsed>0) result=(int)(elapsed*fps/count);
end:
    av_frame_free(&input);
    av_frame_free(&output);
    avfilter_graph_free(&g);
    return result;  // microseconds needed for one second of filtered output
}

JNIEXPORT jint JNICALL
Java_com_github_avbox_osc_player_motion_MotionProbe_measure(JNIEnv *env, jobject self, jint w, jint h, jint fps) {
    return bench(w,h,fps);
}
