LOCAL_PATH:= $(call my-dir)

# Saves a broadcast to a file without re-encoding it (FFmpeg remux).
include $(CLEAR_VARS)
LOCAL_MODULE := ffmpeg_recorder_jni
LOCAL_CFLAGS := -std=c11 -Wall -Werror=return-type -Werror=implicit-function-declaration
LOCAL_SRC_FILES := net_sourceforge_servestream_recorder_StreamRecorder.c \
		stream_recorder.c
LOCAL_SHARED_LIBRARIES := libavformat libavcodec libavutil
LOCAL_LDLIBS := -llog

include $(BUILD_SHARED_LIBRARY)
