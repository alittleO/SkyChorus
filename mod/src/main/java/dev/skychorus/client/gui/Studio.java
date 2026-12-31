package dev.skychorus.client.gui;

import dev.skychorus.client.audio.SongPlayer;
import dev.skychorus.client.config.Config;
import dev.skychorus.client.depot.Depot;
import dev.skychorus.client.desktop.Desktop;
import dev.skychorus.client.online.Online;
import dev.skychorus.client.play.Lyricist;
import dev.skychorus.client.play.Program;
import dev.skychorus.client.play.Stage;
import dev.skychorus.client.sky.SkyRenderer;
import dev.skychorus.client.station.StationClient;

/** 界面要用到的全部东西。界面自己不存播放状态。 */
public record Studio(Config config, SongPlayer songs, Program program, SkyRenderer sky, Stage stage, Lyricist words, StationClient station, Depot depot, Desktop desktop, Online online) {}
