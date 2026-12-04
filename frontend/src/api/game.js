// 终局与本局模式接口
import http from './http'

// 终局结果：GET /api/game/result -> GameResultDTO
export function fetchGameResult() {
  return http.get('/api/game/result')
}

// 可选的一局模式：GET /api/game/modes -> [{code,label,description,totalDays}]
export function fetchGameModes() {
  return http.get('/api/game/modes')
}
