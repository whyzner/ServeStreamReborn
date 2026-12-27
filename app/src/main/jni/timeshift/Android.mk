LOCAL_PATH:= $(call my-dir)

# Plays a broadcast and keeps its last minutes, so that one can go back in it (time shift).
# engine/ is the sound engine of the Windows version (branch "windows", src/engine), unchanged.
include $(CLEAR_VARS)
LOCAL_MODULE := timeshift_jni
LOCAL_CPPFLAGS := -std=c++17 -fexceptions -Wall -Werror=return-type
LOCAL_C_INCLUDES := $(LOCAL_PATH)/engine
LOCAL_SRC_FILES := net_sourceforge_servestream_media_TimeShiftEngine.cpp \
		engine/address.cpp \
		engine/base.cpp \
		engine/connection.cpp \
		engine/decoder.cpp \
		engine/player.cpp \
		engine/ring.cpp \
		engine/session.cpp \
		engine/shelf.cpp \
		engine/timeline.cpp
LOCAL_SHARED_LIBRARIES := libswresample libavcodec libavformat libavutil
LOCAL_LDLIBS := -llog

include $(BUILD_SHARED_LIBRARY)
