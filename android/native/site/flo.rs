use std::{env, fs, io::Write};

fn wav(samples: &[f32], rate: u32, ch: usize) -> Result<Vec<u8>, Box<dyn std::error::Error>> {
    let length = u32::try_from(samples.len().checked_mul(2).ok_or("PCM data too large")?)?;
    let channels = u16::try_from(ch)?;
    let mut out = Vec::with_capacity(44 + length as usize);
    out.extend_from_slice(b"RIFF");
    out.extend_from_slice(&length.checked_add(36).ok_or("WAV too large")?.to_le_bytes());
    out.extend_from_slice(b"WAVEfmt ");
    out.extend_from_slice(&16u32.to_le_bytes());
    out.extend_from_slice(&1u16.to_le_bytes());
    out.extend_from_slice(&channels.to_le_bytes());
    out.extend_from_slice(&rate.to_le_bytes());
    out.extend_from_slice(&(rate * ch as u32 * 2).to_le_bytes());
    out.extend_from_slice(&(channels * 2).to_le_bytes());
    out.extend_from_slice(&16u16.to_le_bytes());
    out.extend_from_slice(b"data");
    out.extend_from_slice(&length.to_le_bytes());
    for n in samples {
        let scaled=n.clamp(-1.,1.) * if *n<0. {32768.} else {32767.};
        out.write_all(&(scaled.round() as i16).to_le_bytes())?;
    }
    Ok(out)
}
fn run() -> Result<(),Box<dyn std::error::Error>> {
    let args:Vec<_>=env::args().collect();
    if args.len()!=5 { return Err("Expected input/output formats and paths".into()); }
    let raw=fs::read(&args[3])?;
    let (samples,rate,channels)=match args[1].as_str() {
        "flo"=>reflo::decode_to_samples(&raw)?,
        "wav"=>{let (s,r,c,_)=reflo::audio::read_audio_from_bytes(&raw)?;(s,r,c)},
        "f32le" if raw.len()%4==0=>(raw.chunks_exact(4).map(|n|f32::from_le_bytes(n.try_into().unwrap())).collect(),44100,1),
        _=>return Err("Invalid audio input".into())
    };
    let data=match args[2].as_str() {
        "flo"=>libflo_audio::Encoder::new(rate,u8::try_from(channels)?,32).encode(&samples,&[])?,
        "wav"=>wav(&samples,rate,channels)?,
        "f32le"=>samples.iter().flat_map(|n|n.to_le_bytes()).collect(),
        _=>return Err("Invalid audio output".into())
    };
    fs::write(&args[4],data)?;
    Ok(())
}
fn main(){if let Err(e)=run(){eprintln!("{e}");std::process::exit(1)}}
