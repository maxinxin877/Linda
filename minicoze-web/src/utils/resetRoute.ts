import { useNavigate } from "react-router-dom"

export const useResetRoute = () => {
    const nagivate = useNavigate()
    return () => nagivate('/')
}