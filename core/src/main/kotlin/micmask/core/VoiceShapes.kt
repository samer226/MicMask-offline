package micmask.core

/**
 * 256 sound shapes for [VoiceRebuilder], 28 band levels each in dB, learned from 26 LibriSpeech speakers
 * (CC BY 4.0, see NOTICE.md) by tools/anoneval/Codebook.kt. Generated: don't edit.
 */
internal object VoiceShapes {
    val ALL: IntArray by lazy { TEXT.map { it - '0' - 48 }.toIntArray() }
    private const val TEXT =
        "srqnlifcb`^ac`]]]WSYYXWVVUUS`abcddddba_]ZZ]`fhfdeggd]VSQkjigeeegikhiloligeb`[MMRPKB=~~~{tnhdbaa_]ZYYXXXRQQPOOPQNcba`^]]]]][Z]cgaWRT_bdgjnoomdltxy{{ulipg`]Z[adcXVRKECBB@|ytnga][]^_][Z[^__^bcb`]YWVT" +
        "yyywtqnjfdabba__^^]YTLFJNMD>{|}}}}}|xqic][ZUOKLIDCFLNHA>]fs{}|{yuqonjd^ZZ_`WPIKHB@?<vtpjd_[YZ]]YVTSTVVV[^cgjkheasuwwwtng_ZUW]eifcddfZJ?AFJHF}~~~|vof_[`acded^RMUMFB@EJNL}~~}yqlkmnlic]WY^_][TMMLGCB@" +
        "yywurnjfcbXY]__[VX]]YVWYYXSMspjbZRLKMRVVWZ][YY[^_`beghigonlifca_^^dfjjd^]`aXX]]]WSOLbdgikmnmhedgmrqh]UT[ZUMORPHCbjqqljmlfeikkgcdgfc]^ZPGHGECiihgeb^YUSWWY]`dfgda`__^]][X_hpssv{xojmnjc]]]UQZ]]SD<DIF" +
        "Y_hqvwvurotrkd``a^[dXMF>?BDCqolgc^ZWWWYZ]]ZXY[^_befd`]ZWq{~~|sj`XWPPRUW[dkl`_^WSQQTS}~}|wog_WT[WSPOR]ilX]ijWCBJIssqomkkklmifb_]YVUUTTSRQPPOLaekorsqnhdhjhaZ[_^Z[ZYVSQLD>mt{}|xqmnpwvm`VOMNSRPOJFDDDB" +
        "rwz{|}}|zue]WUVZZYY[ZVD8=CGClqvxuohc`^]`ehfdd_ZZWOLNMKKInv}~}vlb]]f]TOOS[bbYZZSPOTWThqxwstxrihegloh^X[__YNECEFC?vwvtsuwxwvtngdc^VUYQOF@FIC>>vxz{|{yslgbee^VTY_^a]TJ?KP;1oppomlnruvrmd]VRPRWNR[YQHFJJ" +
        "oy~~||{slmhb^XQJFHOVY_]VMJKKeo{~}uh_ZX^agib[]^XMMMKLSWUR{}~~~~|vkbXPMNNOU^`a`XKAACB?nnmlifa]XUY]bd^USX]]`fihd`^[uvxzzytme`YZ^dihc][XYVUQD?>:]]]]]]ZXWVYYYXVX]`bekproljgd}}{vohb]XVWWY]_aa`^VUWY]]]XT" +
        "iiiigeb_[YZ]`ba`cffbdd`]WPMK}{wrlgb``a_^]]]]]]^YYYXVTSRP}~~~}{yvto`][[^a]RMMNKMRPHCAnprssqle^ZWVVVY_hnla`_VMJNPN]_cfhjmoom__bgjfbdf__^XQJDB?cjprtx|{wuwsjb]XW]]]XPH?=>@=}~}zskd_[YYY[_cb_adgaTJDEGFD" +
        "foy|||{zwuuuqib]W[_]RHC@@AA>u|~{uuyvomssrpld]WTLIDA<;;<=zyvrmjhhjlqjaZUVXYVVUUVWRNNN~|xrkd_]]^]][]]]ZZZ[[ZYYXWVSgeb^ZVTRSUYTQPOORUX`eioquvvuywrkc[URRU_[YZZUPPRY[`cgkllkddbaaabehjecbcc`]^`hihiiiiM2" +
        "{||zwwxwvufa^][UNPWNKPSKGEDBepwtmnsqig_bfhebbed^YOEAFLKGrtuuuvwurqpg_ZVTW_a_]QLE=964hgfdb`^][[__]XUV[]]cgioppoS5ssrpmic]XUVVVWWZagihea_]YVTPnsy|}zqga`]]`flnia]__XM@66<=v{}~}{vpnomf^WRONQUPNMLJIIHF" +
        "hqwumjlmlm`__dijgfe^^ZTPLC;7v{}}|vpmnomqrj^VV]]MC<::CJIFtrokgda__`dca`_]][[_^]][ZYXUX_isyzvohd^[[_dfddf]]b`TEBEFXY]_bfimopjjlmid`_[GUcaMBEOK_`aceghihf_^^afklkhcc^XTQPLH]]]]]]]]]]]Z]bfaZZ^ekonkgdb_" +
        "opqrrqnic_dfhe]XY_`UUVSSRMIFrz}}wkb]YW^cea[]ab^ccWHHMKGFfkrvxxvnfbhjlh`YW[^UURMF<<EG_gpwxskebbZ[]^bgjjifcd]NB@A?}}~~}{vphaggb[TRUYXTVTQRICGHoruxz{zvplkmkgdb]Z[e`F86GO:0glrvumd^[ZTV[__]Z]a`_^^]YVRN" +
        "xxvsqonnnnijigd_XSSTSPE@DHGF}~~}ulfehlgfcabecXQXPJHHGFGEigd`[XVVXZQSX]`_`fjnkhfdb^ZT}~~~|xsqrssndXPLKJLQOLIHHKPNfffffffeeekida``_]]]YY[VQPOLkt|~|tjgijgjhaYVXYUKQTOHDEGH}~~~yqjd`^ZUPPWch_XWSNHGMRTQ" +
        "pruwxyvpie^]]^^[WVVWX]XSOOPOz}~~}vledfklha]^`[VNKHEDEFDBghijkkjgda]`b`ZXZ[Y][YYZ[]]Yt{}~|qf`^]]_cea[USSMKLKJMSSM~~}{voib]ZZ]ailh^WVWPGLTSQIDtsplhedegirld``a]VUWVVTSRRQNkkkjiiknpq`]]`deb`^Z[ZUTOIHH" +
        "_`abccb`][cdhmld_begc]ZYUSRO}|yuqmjiijmhcaa[SQURUWQLJIIGddddcb`]YX]^afd[UX]dccb`___]rssrppqpnkc_^cgb]^_UX_[NCCFDpv{}|zvrtwd_ZVSRSSS]UICJLIFF~~~}{wspmkhlomdWNKMVJFA==@FG{}~~}yskc]cfigaYSRRVURLHGFFD" +
        "wuqmiebabcdghgc^[ZY]]YYXXVJ?}}}|xsmf`]WY_ca^]YVONLKPTRMJyyyxuqlf`]bfklfeiji[PEBDIKD>wvtrokhda`ic]VTUTONWVUU[]bb^qpnlifdcbbb`^]^_]]]XYYXXXWXVjv}|upog][TRRU]digda]TNHINRNqx}~|wpjhj_`]XW[_[SFEEBCLRPO" +
        "}~~}vle`]^lkhdbde`XOLIGJKHECnoooooponmkliaZVU[]UKCDJOPROZZZYYXWWWXY[]]]_dimmmkiihhfcvvutqomkigZ[]``]]^_Z]ZTNGGJKkigda^ZXWVWVVWXVTTVY]dhmpqqoyywuqmhc^]_afknkhebd[GOICJ91yyxwtohaZVXZ]]]]^cfed]TKGGIG" +
        "}}|xtqppqqmkicWMHINOMMPTUUROblx}}wmfa]`bgg^VTY]VWUPONMLJ{{{zxupjd_aflia_ca]UMBEONFA?xvtplhdbaabcdda]YYZZYWVWVTOI}~~~xngdddid_]^`]RORROMLHFC@yz{zywsnifkmlg`[ZZWUQMFEGHC?pqppnlhc_]XX[ailhc`YYZXWSNKH" +
        "qy}~}{wnge[^bfea][ZWVQNIB=:8jigecaaacdgikjecbb`_^]YWUSPLTVWZ]]]]ZYVTSSTV]ddhpsrpqrplnmlkigdb_^]]`eid^`cb_[XXVVURt{~~{phhlnrmgdaZPLLNQUQF@?@?oswzyvpjggjheaZSOOQTSWYWURNJvwxxwtpic_VVY`hiaWTYURPNMORP" +
        "}}{xtpkgcaZXXY]]]]^[ZZSMLOQNrrpnkgc`][_acdca``_]]_^[WTSRxvrnid`^^____``]ZZZYY]_^[XTQedcb`^ZWUTTSUX[[]`b]_djnpojfmw}}wjbbef__`dhheb^ROTVRMIHEjjkllllkigha]ZXVV[`__]^^^^H4hikmnpsssrjmpmd^]``^]TNG@=>>" +
        "defffgjmnmjmlf_^aa]SXYPJILPO|}~~~~}zsiaZVUWXURRUKA?BFGED][ZXVTRQQRQQTY_cfkopsqnljigd~}{vqlheefhggc]URV]QPVWQMNPMhjlopokfb_adimmjd]YZTW[TMKKHjr{}|shbab`][Z]aa]VSVYMBHNJEutroligfffdcbbbb_]ZYVPRWSJHF" +
        "uvwwvurmheg`YVUW]bbaZMINOKJH~~~}{uoic`ba][ZZXSPTPMLMMNOLmkhc_[YY[]_^^^ZUT[`dgjiea]ZWboz|vpqpg_ZZZ]``][[]]_XQPMMKxwtoje_[XX]_djkgc``][XUTSQPN}}|xrmgb_]]^_]WUVVUSSTSSSTUShknprsqkfbehid^]bfdY[UIGLMIE" +
        "___]]YVSQPVY^dimnnmcdeddeeebkjihfdba__heb_][YZZ]^^ZVV[_]|{xrkd]WTTSRSX_ed]Z[_cca]YVSvtpkfa^]_adda]Z[]][[[[[[ZYYWmpsuvy{zyvkc[VWZZVV`^WR==M:1mqtwxwskc]VX_ecZV]`^]]WOLKJEr|~}ukhe`]hb[TQTYZWVUXXMHKNK" +
        "igda][]^cfqspjdaadbabc^WQPQOSSUVXYYXWW[_ejnonmkgeba`^]YUa`^[YVUUVXZ]^]Z[]^]`ejorqnljeedba`__`abba_^^^``]]]]^_`a_foz}}zrlhfilmkie]UQPMIEA@@?=kjhfca_^^_]]^__``aa`bceeedM6mx~}zwsjbdbbdggaZ[]YQFFKNJ<5" +
        "^ht|}zslhdiffjkc]]`TVWUH99@@eowwssyytqppojdba]WZWRHCFH=6pw|}}}|{tj_YTQQQQPQJFDJQRQKF[aiqvvpf^Z]^bgf^Z_a]Z]]WNGFD}}}zwsokgdeiiea``]ZKC>?ELMHE}~}{xtqnkj^]_bdd`YUNPZZMEBCAmpstuvurnmqple[RNSZQPSPLWVI@" +
        "vwxxyzzwtq^YTSTX]^][[ULIEDJJ|}|{xvuspnrrnjg_VQPYSLF@<:87|~~~vkjmkeTTX`ed_]]PPQOMLLLI~~~yrkfcbcbefc][]]XVSLFKSTNIjt}~|tnid_abglgZTX]QOJCBLRLHw|~}yqlfbaadiliedc_`ZLHMIB=:~}yrkeaadgca_]][YXXXWWVUTTSP" +
        "clsrmmrusqljhie]Z]]TTUVK?DJJfffeedca_^^`gmlc]]`_][Z]^]WPtz}~}umhecYWX]_^YVULIIGJLMLIdq{yqnpka_diomf]UTVXPD;>KRPN~~~|wqlgcaeb`acaYTVa_UTNLP<1z}~~}xqkiiijd[WY[RMNHHHDDFJJ{yvrnjgeeffc_[XWVUU]]XWVVVA2" +
        "jt||vqqrpopturk]RNMGPSPB6<GI{xtoid`_`alnpmf]VWZYVUSNKKIFeltyzwroqsph_ZYZVPPUSVRLJGDAxyzzwsme]WVX]^[VSVYSRTUWXYWUqw||woifdelrsk]ROQUURMHJNNJFjt|}xmfb]Y]XSPQYdjhdce_WJGKJs{}|tnmmkikgaZWY]ZUWTROJGILJ" +
        "fr|}{xwoc_ilpqmib][_SE>=BD=8jjiihgedbabdfhfc`_]XXXYYXVTQjt|~{obZVUX[`fkmjgdYTKOTOFC@tuutspke`]`de_XW[YT^]UQYSKLMmmllkjhfcba_][]][[ZUVXXYZ]][|~~|sh`[VSQSW]djjea][TTTJJOQbehjmpssomhkrtn`TOOO[a[C7<IF" +
        "q{~|tpqlc`YXY]dig`Z[TMIGHLNLjmooorwyyzrrmd[WUSRNIHKKEB@=adfhijntwvqnha^^bfe^^]VJB@@?|}~}}|zyzz|ylZNHGGNICA@@CEB>tsplgb]WTSUTVXYWUY]`djnolhfcfp{~}|xsolmd]WSQQV]URPNLKKIGzxtojfdceggedfe]UX]UWZWQMJHE" +
        "hnsusolhececcfifaa`Y__YM;7BCtttrpnkhecYXWVUUW[^YWTSTUYZWcb`_]ZXWWXYWWX]`abcppmkigd`]^__``_^[YWSVZ_dfimokjigfdb`]stusqprrsrklkg`XRSUVVYWRKDCA}~~}yrmigfcfgd`^]UPUMDCJNMJGlv{xpnpnhgceiifca]UYYVPKHC?=" +
        "stuutsojea_cfda`_[WYXTPPNJEAsqokgc_][Z[YWVX[]ZUWX]`cffecbcefhhheb_a][WTPPU]aeikjfc`^~}zuoic_]]YYY]clmic_[TPNMLKI^^^]^^`aceeffc_^``^``aaaba`^onmljihhhipng_ZYXWUebXOPQNLJrplhda_`cejc]YY]`^^]]]]]]]][" +
        "rtuuttroljf_[[]]VTWPONORT[[Wwxxwvutqold^XSNLLPWba_ZWQIECknpqruwusrtph_XSS[_][TIC@AFF{{ywtromkic]UONOUZYUSRRTVURN}{xtojfcaa`bgjhaWSS^^XOHHLLImkhc_ZVTTU^_^]Z[^bdjheca_^]Z]eputsv{ztpprpkfefaRF?@EGC98" +
        "llmmljgb]Y]ZYYYYWWYZ]`bda^[Xyxwtpjd]WT[^cggegkk]WQOPRSOKnv{xtv{yutnf_]]`]Y[]RE::CJGDyxurmhc_]]][YZ^dfd`_]XUTQNKH^jvzvpprohfif]SMNTZ]YSYYOGJMnmkigecccdb`__abcdc]]_]ZTMLKnprsttrnhdeca`_]TMLQRZ]YWTSR" +
        "fmuyysmjjjhd`^_bdaXUWXRGDCECinpnjkqsnhfeeilifgga`[SKB:9:x|}~}}ztturtrk]OIHKb^P@8=G:2pnkgc_]]]^eda^]_^YUWW[]`b`^[gr|~}xqg[VY[`edbba^^ZRLIGFEBppoomljgdbbcccccdc``]SPRMFEDTTTUUTSRRS_bghb]]abbeffhiikg" +
        "ppqponmkhfihfb_]YXWYYXTRPNMJikmnopqnkhbejmjc[XW]ZXVOHFEBhkoqrturmj___`ba^]]ZUSTQONNKYZ]_accb`^[^cb_^`^Y[]_aefc`]ttutqmga]Y[^bc^ZZ_`][ZXWVUSQ}~~~}{xsni`ZVSQQU_c`RJIECDHGlw}|wuwrjjaacgif`ZYTNGLOFBGH" +
        "iovxwtphccXVVVX^egb]^c]ODIOMt{}~|xrg][_[XVVYagf[UOMKIIHD}~~ypf`^_afghgf`ULLPMKLONJIGgfdb_]ZYZZXWXZ]dlni]]^_`bdfelkigda^[ZY]]^`cghf`Z[]^_^[YV[ckomkmrrmwwsk`UOORTWYVQA9BF}~~}{vrlhd^bfbYRQUXTRPOPMJHE" +
        "]enrqnouwttnd^Z]_^[YWRPOOO@4}~~~zskc[XTRRQRZfmgVUSMMPWXTefiklkgb]Zhjopja^cfe_YWRNPPM~~}ytokhggccca^ZVVVUSRPONMLI"
}
