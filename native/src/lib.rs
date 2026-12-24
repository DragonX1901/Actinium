mod pixels;

use std::slice;

#[no_mangle]
pub extern "system" fn Java_net_actinium_interop_NativePixels_convert(
    _env: *mut std::ffi::c_void,
    _class: *mut std::ffi::c_void,
    src: i64,
    src_len: i32,
    start: i32,
    stride: i32,
    width: i32,
    height: i32,
    format: i32,
    kind: i32,
    dst: i64,
) -> u8 {
    if src == 0 || dst == 0 || src_len < 0 || width <= 0 || height <= 0 || start < 0 || stride < 0 {
        return 0;
    }
    let out_len = width as usize * height as usize * 4;
    let source = unsafe { slice::from_raw_parts(src as *const u8, src_len as usize) };
    let target = unsafe { slice::from_raw_parts_mut(dst as *mut u8, out_len) };
    let job = pixels::Job {
        start: start as usize,
        stride: stride as usize,
        width: width as usize,
        height: height as usize,
        format: format as u32,
        kind: kind as u32,
    };
    pixels::convert(source, target, &job) as u8
}
