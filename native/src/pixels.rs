const RED: u32 = 0x1903;
const GREEN: u32 = 0x1904;
const BLUE: u32 = 0x1905;
const ALPHA: u32 = 0x1906;
const RGB: u32 = 0x1907;
const RGBA: u32 = 0x1908;
const LUMINANCE: u32 = 0x1909;
const LUMINANCE_ALPHA: u32 = 0x190A;
const BGR: u32 = 0x80E0;
const BGRA: u32 = 0x80E1;
const RG: u32 = 0x8227;
const DEPTH_COMPONENT: u32 = 0x1902;
const RED_INTEGER: u32 = 0x8D94;
const RGB_INTEGER: u32 = 0x8D98;

const BYTE: u32 = 0x1400;
const UNSIGNED_BYTE: u32 = 0x1401;
const SHORT: u32 = 0x1402;
const UNSIGNED_SHORT: u32 = 0x1403;
const INT: u32 = 0x1404;
const UNSIGNED_INT: u32 = 0x1405;
const FLOAT: u32 = 0x1406;
const HALF_FLOAT: u32 = 0x140B;
const USHORT_565: u32 = 0x8363;
const USHORT_4444: u32 = 0x8033;
const USHORT_5551: u32 = 0x8034;
const UINT_8888: u32 = 0x8035;
const UINT_8888_REV: u32 = 0x8367;

pub struct Job {
    pub start: usize,
    pub stride: usize,
    pub width: usize,
    pub height: usize,
    pub format: u32,
    pub kind: u32,
}

fn components(format: u32) -> usize {
    match format {
        RED | GREEN | BLUE | ALPHA | LUMINANCE | DEPTH_COMPONENT | RED_INTEGER => 1,
        RG | LUMINANCE_ALPHA => 2,
        RGB | BGR | RGB_INTEGER => 3,
        _ => 4,
    }
}

fn component_bytes(kind: u32) -> usize {
    match kind {
        BYTE | UNSIGNED_BYTE => 1,
        SHORT | UNSIGNED_SHORT | HALF_FLOAT => 2,
        INT | UNSIGNED_INT | FLOAT => 4,
        _ => 0,
    }
}

fn bytes_per_pixel(format: u32, kind: u32) -> usize {
    match kind {
        USHORT_565 | USHORT_4444 | USHORT_5551 => 2,
        UINT_8888 | UINT_8888_REV => 4,
        _ => match component_bytes(kind) {
            0 => 4,
            bytes => components(format) * bytes,
        },
    }
}

pub fn convert(src: &[u8], dst: &mut [u8], job: &Job) -> bool {
    let pixel = bytes_per_pixel(job.format, job.kind);
    if job.kind == UNSIGNED_BYTE && fast_bytes(src, dst, job, pixel) {
        return true;
    }
    let mut handled = true;
    for y in 0..job.height {
        let row = job.start + y * job.stride;
        let out_row = &mut dst[y * job.width * 4..(y + 1) * job.width * 4];
        for (x, out) in out_row.chunks_exact_mut(4).enumerate() {
            let at = row + x * pixel;
            match src.get(at..at + pixel) {
                Some(texel) => handled &= write_pixel(out, texel, job.format, job.kind),
                None => out.copy_from_slice(&[0, 0, 0, 0xFF]),
            }
        }
    }
    handled
}

fn fast_bytes(src: &[u8], dst: &mut [u8], job: &Job, pixel: usize) -> bool {
    let row_bytes = job.width * pixel;
    let last = job.start + (job.height - 1) * job.stride + row_bytes;
    if last > src.len() {
        return false;
    }
    for y in 0..job.height {
        let at = job.start + y * job.stride;
        let row = &src[at..at + row_bytes];
        let out = &mut dst[y * job.width * 4..(y + 1) * job.width * 4];
        match job.format {
            RGBA => out.copy_from_slice(row),
            BGRA => {
                for (o, i) in out.chunks_exact_mut(4).zip(row.chunks_exact(4)) {
                    o.copy_from_slice(&[i[2], i[1], i[0], i[3]]);
                }
            }
            RGB | RGB_INTEGER => {
                for (o, i) in out.chunks_exact_mut(4).zip(row.chunks_exact(3)) {
                    o.copy_from_slice(&[i[0], i[1], i[2], 0xFF]);
                }
            }
            BGR => {
                for (o, i) in out.chunks_exact_mut(4).zip(row.chunks_exact(3)) {
                    o.copy_from_slice(&[i[2], i[1], i[0], 0xFF]);
                }
            }
            RED | RED_INTEGER => {
                for (o, &v) in out.chunks_exact_mut(4).zip(row) {
                    o.copy_from_slice(&[v, 0, 0, 0xFF]);
                }
            }
            ALPHA => {
                for (o, &v) in out.chunks_exact_mut(4).zip(row) {
                    o.copy_from_slice(&[0, 0, 0, v]);
                }
            }
            LUMINANCE => {
                for (o, &v) in out.chunks_exact_mut(4).zip(row) {
                    o.copy_from_slice(&[v, v, v, 0xFF]);
                }
            }
            RG => {
                for (o, i) in out.chunks_exact_mut(4).zip(row.chunks_exact(2)) {
                    o.copy_from_slice(&[i[0], i[1], 0, 0xFF]);
                }
            }
            _ => return false,
        }
    }
    true
}

fn u16_at(texel: &[u8], at: usize) -> u32 {
    u16::from_ne_bytes([texel[at], texel[at + 1]]) as u32
}

fn u32_at(texel: &[u8], at: usize) -> u32 {
    u32::from_ne_bytes([texel[at], texel[at + 1], texel[at + 2], texel[at + 3]])
}

fn expand(value: u32, bits: u32) -> u8 {
    let max = (1u32 << bits) - 1;
    ((value * 255 + max / 2) / max) as u8
}

fn write_pixel(out: &mut [u8], texel: &[u8], format: u32, kind: u32) -> bool {
    match kind {
        USHORT_565 => {
            let v = u16_at(texel, 0);
            out.copy_from_slice(&[
                expand((v >> 11) & 0x1F, 5),
                expand((v >> 5) & 0x3F, 6),
                expand(v & 0x1F, 5),
                0xFF,
            ]);
            true
        }
        USHORT_4444 => {
            let v = u16_at(texel, 0);
            out.copy_from_slice(&[
                expand((v >> 12) & 0xF, 4),
                expand((v >> 8) & 0xF, 4),
                expand((v >> 4) & 0xF, 4),
                expand(v & 0xF, 4),
            ]);
            true
        }
        USHORT_5551 => {
            let v = u16_at(texel, 0);
            out.copy_from_slice(&[
                expand((v >> 11) & 0x1F, 5),
                expand((v >> 6) & 0x1F, 5),
                expand((v >> 1) & 0x1F, 5),
                if v & 1 != 0 { 0xFF } else { 0 },
            ]);
            true
        }
        UINT_8888 => {
            let v = u32_at(texel, 0);
            ordered(out, format, [(v >> 24) as u8, (v >> 16) as u8, (v >> 8) as u8, v as u8]);
            true
        }
        UINT_8888_REV => {
            let v = u32_at(texel, 0);
            ordered(out, format, [v as u8, (v >> 8) as u8, (v >> 16) as u8, (v >> 24) as u8]);
            true
        }
        _ => write_components(out, texel, format, kind),
    }
}

fn write_components(out: &mut [u8], texel: &[u8], format: u32, kind: u32) -> bool {
    let size = component_bytes(kind);
    if size == 0 {
        out.copy_from_slice(&[0x80, 0x80, 0x80, 0xFF]);
        return false;
    }
    let count = components(format);
    let c0 = component(texel, 0, kind);
    let c1 = if count > 1 { component(texel, size, kind) } else { 0 };
    let c2 = if count > 2 { component(texel, size * 2, kind) } else { 0 };
    let c3 = if count > 3 { component(texel, size * 3, kind) } else { 0xFF };
    ordered(out, format, [c0, c1, c2, c3]);
    true
}

fn component(texel: &[u8], at: usize, kind: u32) -> u8 {
    match kind {
        FLOAT => {
            let f = f32::from_bits(u32_at(texel, at));
            (f.clamp(0.0, 1.0) * 255.0 + 0.5).floor() as u8
        }
        SHORT | UNSIGNED_SHORT => (u16_at(texel, at) >> 8) as u8,
        INT | UNSIGNED_INT => (u32_at(texel, at) >> 24) as u8,
        _ => texel[at],
    }
}

fn ordered(out: &mut [u8], format: u32, [c0, c1, c2, c3]: [u8; 4]) {
    out.copy_from_slice(&match format {
        RED | RED_INTEGER => [c0, 0, 0, 0xFF],
        GREEN => [0, c0, 0, 0xFF],
        BLUE => [0, 0, c0, 0xFF],
        ALPHA => [0, 0, 0, c0],
        LUMINANCE => [c0, c0, c0, 0xFF],
        LUMINANCE_ALPHA => [c0, c0, c0, c1],
        RG => [c0, c1, 0, 0xFF],
        RGB | RGB_INTEGER => [c0, c1, c2, 0xFF],
        BGR => [c2, c1, c0, 0xFF],
        BGRA => [c2, c1, c0, c3],
        _ => [c0, c1, c2, c3],
    });
}
