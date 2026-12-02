//! Android: no ONNX Runtime, so the neural upscaler is unavailable.
//! Same API as `upscale.rs`; `new()` always fails, so upscaling stays off.

pub struct Upscaler {
    pub scale: usize,
}

impl Upscaler {
    pub fn new() -> Result<Self, String> {
        Err("neural upscaling is not available on Android".into())
    }

    #[allow(dead_code)]
    pub fn from_file(_path: &str) -> Result<Self, String> {
        Self::new()
    }

    pub fn upscale(
        &mut self,
        _grayscale: &[u8],
        _width: usize,
        _height: usize,
    ) -> Result<(Vec<u8>, usize, usize), String> {
        Err("neural upscaling is not available on Android".into())
    }
}
