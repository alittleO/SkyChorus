/* Copyright (c) 2006-2011 Skype Limited. All Rights Reserved
   Ported to Java by Logan Stromberg

   Redistribution and use in source and binary forms, with or without
   modification, are permitted provided that the following conditions
   are met:

   - Redistributions of source code must retain the above copyright
   notice, this list of conditions and the following disclaimer.

   - Redistributions in binary form must reproduce the above copyright
   notice, this list of conditions and the following disclaimer in the
   documentation and/or other materials provided with the distribution.

   - Neither the name of Internet Society, IETF or IETF Trust, nor the
   names of specific contributors, may be used to endorse or promote
   products derived from this software without specific prior written
   permission.

   THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS
   ``AS IS'' AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT
   LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR
   A PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER
   OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL,
   EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO,
   PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR
   PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF
   LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING
   NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
   SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package dev.skychorus.lib.concentus;

class Stereo {

    /// <summary>
    /// Decode mid/side predictors
    /// </summary>
    /// <param name="psRangeDec">I/O  Compressor data structure</param>
    /// <param name="pred_Q13">O Predictors</param>
    static void silk_stereo_decode_pred(
            EntropyCoder psRangeDec,
            int[] pred_Q13) {
        int n;
        int[][] ix = Arrays.InitTwoDimensionalArrayInt(2, 3);
        int low_Q13, step_Q13;

        // Entropy decoding
        n = psRangeDec.dec_icdf(SilkTables.silk_stereo_pred_joint_iCDF, 8);
        ix[0][2] = Inlines.silk_DIV32_16(n, 5);
        ix[1][2] = n - 5 * ix[0][2];
        for (n = 0; n < 2; n++) {
            ix[n][0] = psRangeDec.dec_icdf(SilkTables.silk_uniform3_iCDF, 8);
            ix[n][1] = psRangeDec.dec_icdf(SilkTables.silk_uniform5_iCDF, 8);
        }

        // Dequantize
        for (n = 0; n < 2; n++) {
            ix[n][0] += 3 * ix[n][2];
            low_Q13 = SilkTables.silk_stereo_pred_quant_Q13[ix[n][0]];
            step_Q13 = Inlines.silk_SMULWB(SilkTables.silk_stereo_pred_quant_Q13[ix[n][0] + 1] - low_Q13,
                    ((int) ((0.5f / SilkConstants.STEREO_QUANT_SUB_STEPS) * ((long) 1 << (16)) + 0.5))/*Inlines.SILK_CONST(0.5f / SilkConstants.STEREO_QUANT_SUB_STEPS, 16)*/);
            pred_Q13[n] = Inlines.silk_SMLABB(low_Q13, step_Q13, 2 * ix[n][1] + 1);
        }

        /* Subtract second from first predictor (helps when actually applying these) */
        pred_Q13[0] -= pred_Q13[1];
    }

    /// <summary>
    /// Decode mid-only flag
    /// </summary>
    /// <param name="psRangeDec">I/O  Compressor data structure</param>
    /// <param name="decode_only_mid">O    Flag that only mid channel has been coded</param>
    static void silk_stereo_decode_mid_only(
            EntropyCoder psRangeDec,
            BoxedValueInt decode_only_mid
    ) {
        /* Decode flag that only mid channel is coded */
        decode_only_mid.Val = psRangeDec.dec_icdf(SilkTables.silk_stereo_only_code_mid_iCDF, 8);
    }

    /// <summary>
    /// Convert adaptive Mid/Side representation to Left/Right stereo signal
    /// </summary>
    /// <param name="state">I/O  State</param>
    /// <param name="x1">I/O  Left input signal, becomes mid signal</param>
    /// <param name="x2">I/O  Right input signal, becomes side signal</param>
    /// <param name="pred_Q13">I    Predictors</param>
    /// <param name="fs_kHz">I    Samples rate (kHz)</param>
    /// <param name="frame_length">I    Number of samples</param>
    static void silk_stereo_MS_to_LR(
            StereoDecodeState state,
            short[] x1,
            int x1_ptr,
            short[] x2,
            int x2_ptr,
            int[] pred_Q13,
            int fs_kHz,
            int frame_length) {
        int n, denom_Q16, delta0_Q13, delta1_Q13;
        int sum, diff, pred0_Q13, pred1_Q13;

        /* Buffering */
        System.arraycopy(state.sMid, 0, x1, x1_ptr, 2);
        System.arraycopy(state.sSide, 0, x2, x2_ptr, 2);
        System.arraycopy(x1, x1_ptr + frame_length, state.sMid, 0, 2);
        System.arraycopy(x2, x2_ptr + frame_length, state.sSide, 0, 2);

        /* Interpolate predictors and add prediction to side channel */
        pred0_Q13 = state.pred_prev_Q13[0];
        pred1_Q13 = state.pred_prev_Q13[1];
        denom_Q16 = Inlines.silk_DIV32_16((int) 1 << 16, SilkConstants.STEREO_INTERP_LEN_MS * fs_kHz);
        delta0_Q13 = Inlines.silk_RSHIFT_ROUND(Inlines.silk_SMULBB(pred_Q13[0] - state.pred_prev_Q13[0], denom_Q16), 16);
        delta1_Q13 = Inlines.silk_RSHIFT_ROUND(Inlines.silk_SMULBB(pred_Q13[1] - state.pred_prev_Q13[1], denom_Q16), 16);
        for (n = 0; n < SilkConstants.STEREO_INTERP_LEN_MS * fs_kHz; n++) {
            pred0_Q13 += delta0_Q13;
            pred1_Q13 += delta1_Q13;
            sum = Inlines.silk_LSHIFT(Inlines.silk_ADD_LSHIFT(x1[x1_ptr + n] + x1[x1_ptr + n + 2], x1[x1_ptr + n + 1], 1), 9);
            /* Q11 */
            sum = Inlines.silk_SMLAWB(Inlines.silk_LSHIFT((int) x2[x2_ptr + n + 1], 8), sum, pred0_Q13);
            /* Q8  */
            sum = Inlines.silk_SMLAWB(sum, Inlines.silk_LSHIFT((int) x1[x1_ptr + n + 1], 11), pred1_Q13);
            /* Q8  */
            x2[x2_ptr + n + 1] = (short) Inlines.silk_SAT16(Inlines.silk_RSHIFT_ROUND(sum, 8));
        }
        pred0_Q13 = pred_Q13[0];
        pred1_Q13 = pred_Q13[1];
        for (n = SilkConstants.STEREO_INTERP_LEN_MS * fs_kHz; n < frame_length; n++) {
            sum = Inlines.silk_LSHIFT(Inlines.silk_ADD_LSHIFT(x1[x1_ptr + n] + x1[x1_ptr + n + 2], x1[x1_ptr + n + 1], 1), 9);
            /* Q11 */
            sum = Inlines.silk_SMLAWB(Inlines.silk_LSHIFT((int) x2[x2_ptr + n + 1], 8), sum, pred0_Q13);
            /* Q8  */
            sum = Inlines.silk_SMLAWB(sum, Inlines.silk_LSHIFT((int) x1[x1_ptr + n + 1], 11), pred1_Q13);
            /* Q8  */
            x2[x2_ptr + n + 1] = (short) Inlines.silk_SAT16(Inlines.silk_RSHIFT_ROUND(sum, 8));
        }
        state.pred_prev_Q13[0] = (short) (pred_Q13[0]);
        state.pred_prev_Q13[1] = (short) (pred_Q13[1]);

        /* Convert to left/right signals */
        for (n = 0; n < frame_length; n++) {
            sum = x1[x1_ptr + n + 1] + (int) x2[x2_ptr + n + 1];
            diff = x1[x1_ptr + n + 1] - (int) x2[x2_ptr + n + 1];
            x1[x1_ptr + n + 1] = (short) Inlines.silk_SAT16(sum);
            x2[x2_ptr + n + 1] = (short) Inlines.silk_SAT16(diff);
        }
    }

}
