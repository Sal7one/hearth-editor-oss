#pragma once
// The pinned Marian source uses its original relative include path. Keep its
// bytes intact and resolve the vendor header through the configured include
// directory instead of vendoring a second ONNX Runtime header tree.
#include <onnxruntime/onnxruntime_c_api.h>
