package net.sourceforge.lame.mp3;

import net.sourceforge.lame.mpg.MPGLib;

/**
 * Minimal stand-in for the original file reader (which needs javax.sound, unavailable on Android).
 * The app feeds PCM samples itself; the encoder only wires this module up.
 */
public class GetAudio {
  public enum SoundFileFormat {
    sf_unknown, sf_raw, sf_wave, sf_aiff, sf_mp1, sf_mp2, sf_mp3, sf_mp123, sf_ogg
  }

  public void setModules(Parse parse2, MPGLib mpg2) {
  }
}
